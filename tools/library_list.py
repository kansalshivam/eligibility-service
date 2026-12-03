"""Writes docs/Libraries in the image.md: every Java library the service runs with (from Maven) and every system
package in the built image (from the image itself). Run for each release, after building the image:

    python -I tools/library_list.py egovio/eligibility-service:<version>

Needs JAVA_HOME (for mvnw) and Docker. Reads only; changes nothing but the output file.
"""
import datetime
import os
import pathlib
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
SERVICE = HERE.parent
OUT = SERVICE / "docs" / "Libraries in the image.md"


def java_libraries():
    with tempfile.TemporaryDirectory() as tmp:
        listing = pathlib.Path(tmp) / "deps.txt"
        mvnw = SERVICE / ("mvnw.cmd" if os.name == "nt" else "mvnw")
        subprocess.run([str(mvnw), "-q", "-o", "dependency:list", "-DincludeScope=runtime",
                        "-DoutputFile=" + str(listing)], cwd=SERVICE, check=True)
        rows = set()
        for line in listing.read_text(encoding="utf-8").splitlines():
            line = line.strip().split(" -- ")[0]
            parts = line.split(":")
            if len(parts) >= 5 and parts[-1] in ("compile", "runtime"):
                rows.add((parts[0], parts[1], parts[3]))
        return sorted(rows)


def system_packages(image):
    out = subprocess.run(["docker", "run", "--rm", "--entrypoint", "sh", image, "-c",
                          "apk info -v 2>/dev/null | sort; echo '##'; java -version 2>&1 | head -1"],
                         capture_output=True, text=True, check=True).stdout
    pkgs, java = out.split("##")
    return [p for p in pkgs.split() if p], java.strip()


def main():
    image = sys.argv[1] if len(sys.argv) > 1 else "egovio/eligibility-service:0.2.0"
    libs = java_libraries()
    pkgs, java = system_packages(image)
    lines = [f"# Libraries in the image ({image})", "",
             f"Written by `tools/library_list.py` on {datetime.date.today().isoformat()}. Part of the release checklist:",
             "what is inside the image, so a reviewer can check it against known issues. Image scan of the same image:",
             "`deploy/test/trivy-report.txt`.", "",
             f"Runtime: {java}", "",
             f"## Java libraries ({len(libs)})", "", "| Group | Library | Version |", "|---|---|---|"]
    lines += [f"| {g} | {a} | {v} |" for g, a, v in libs]
    lines += ["", f"## System packages in the image ({len(pkgs)})", "",
              "Base image `eclipse-temurin:25-jre-alpine`, upgraded at build (`apk upgrade`).", ""]
    lines += [f"- {p}" for p in pkgs]
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"wrote {OUT} ({len(libs)} Java libraries, {len(pkgs)} system packages)")


if __name__ == "__main__":
    main()
