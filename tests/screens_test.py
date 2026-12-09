"""Browser test of the block's own screens, through the stand-in host (demo/index.html).

Starts the built jar twice on a free local port (nothing outside this machine is touched):
  run 1, no extra frame origins: the whole journey, then a host on ANOTHER origin (a second local server) must be ignored by the screens;
  run 2, that other origin allowed (UI_ALLOWED_HOST_ORIGINS): the same host is now served.
  (Run 1: the frame-ancestors header stops the browser from showing the screen in the unlisted host's frame.)

    python tests/screens_test.py          (after ./mvnw package; needs Java 25 and Playwright)

Exit code 1 if any check fails.
"""
import json
import os
import pathlib
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request

from playwright.sync_api import sync_playwright

SERVICE = pathlib.Path(__file__).resolve().parent.parent
JARS = sorted((SERVICE / "target").glob("eligibility-service-*.jar"), key=lambda f: f.stat().st_mtime)
JAVA = shutil.which("java", path=os.path.join(os.environ["JAVA_HOME"], "bin")) if os.environ.get("JAVA_HOME") else shutil.which("java")
results = []


def record(name, ok, detail=""):
    results.append({"check": name, "pass": bool(ok), "detail": str(detail)})
    print(("PASS " if ok else "FAIL ") + name + (f"  ({detail})" if detail else ""), flush=True)


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def start(port, publish_dir, origins=""):
    # No login server on this computer, so publishing runs without a login (the file store only allows that).
    env = dict(os.environ, ELIGIBILITY_PUBLISH_DIR=str(publish_dir), UI_ALLOWED_HOST_ORIGINS=origins, PUBLISH_LOGIN="none")
    proc = subprocess.Popen([JAVA, "-jar", str(JARS[-1]), f"--server.port={port}"], env=env,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(90):
        try:
            urllib.request.urlopen(f"http://127.0.0.1:{port}/eligibility/v1/info", timeout=2)
            return proc
        except Exception:
            time.sleep(1)
    proc.kill()
    raise SystemExit("service did not start")


def stop(proc):
    proc.terminate()
    try:
        proc.wait(15)
    except subprocess.TimeoutExpired:
        proc.kill()


def editing_keeps_the_rule(page, base):
    """Changing only a rule's words or number must not drop the parts the form does not show."""
    page.goto(base + "/ui/rules.html", wait_until="networkidle")
    page.locator(".rulecard").first.wait_for()
    under5 = {"field": "age", "op": "lessThan", "value": 5}
    checks = [{"field": "people", "fn": "count", "where": under5, "op": "greaterThan", "value": 0},
              {"field": "people", "fn": "sum", "of": "income", "op": "lessThan", "value": 100}]
    rules = [{"id": f"R{i}", "kind": "ANSWER", "label": {"text": {"en": "x"}}, "check": c} for i, c in enumerate(checks)]
    page.locator("details summary").first.click()
    page.fill("#json", json.dumps({"code": "T", "appliesTo": {"serviceCode": "T"}, "rules": rules}))
    page.click("#applyJson")
    for i in (0, 1):
        page.click(f"[data-edit='{i}']")
        page.fill("#eLabel", "new words")
        page.click("#saveRule")
    same = [r["check"] for r in json.loads(page.input_value("#json"))["rules"]]
    record("editing a rule's words keeps its condition", same == checks)
    for i in (0, 1):
        page.click(f"[data-edit='{i}']")
        page.fill("#eValue", "7")
        page.click("#saveRule")
    changed = [r["check"] for r in json.loads(page.input_value("#json"))["rules"]]
    record("editing a rule's number changes only the number", changed == [dict(c, value=7) for c in checks])


def journey(page, base):
    errors = []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.goto(base + "/demo/index.html", wait_until="networkidle")
    record("host loads with the benefit example", "EXAMPLE_PSSB_IDOSOS_ELIGIBILITY" in page.inner_text("#ruleRef"),
           page.inner_text("#ruleRef"))

    # Designer: open the block's rule screen, change the age rule to 65, publish a new version.
    page.click("#openRules")
    rules = page.frame_locator("#rulesFrame")
    rules.locator(".rulecard").first.wait_for()
    record("rule screen shows the rules in plain words",
           "is at least 60" in rules.locator(".rulecard").first.inner_text())
    rules.locator("[data-edit='0']").click()
    rules.locator("#eValue").fill("65")
    rules.locator("#saveRule").click()
    rules.locator("#pubBtn:not([disabled])").wait_for()
    rules.locator("#pubBtn").click()
    rules.locator("#pubOut").filter(has_text="version 2").wait_for()
    record("publishing creates version 2", True)
    page.locator("#ruleRef").filter(has_text="version 2").wait_for(timeout=5000)
    record("host picks up the new version from the screen's message", True, page.inner_text("#ruleRef"))
    page.click("#closeRules")

    # Applicant: flag mode, then stop mode.
    page.click("#tab2")
    page.get_by_role("button", name="A grandson can work").click()
    page.click("#submitApp")
    page.locator("#submitOut .pill").wait_for()
    record("flag mode: submitted and flagged, not refused", "Flagged for the officer" in page.inner_text("#submitOut"))
    record("the call pins rule version 2", '"ruleSetVersion": 2' in page.inner_text("#callOut"))
    record("the step is set up from one choice (mode FLAG, not required)",
           '"mode": "FLAG"' in page.inner_text("#cfg") and '"required": false' in page.inner_text("#cfg"))
    page.click("#tab1")
    page.check("input[name=mode][value=STOP]")
    page.click("#tab2")
    page.get_by_role("button", name="A grandson can work").click()
    page.click("#submitApp")
    page.locator("#submitOut").filter(has_text="Stopped").wait_for()
    record("stop mode: the action is stopped with HTTP 422 and the reason",
           "HTTP 422" in page.inner_text("#submitOut") and "able to work" in page.inner_text("#submitOut"))

    # Officer: the block's panel and the summary to the host's comments.
    page.click("#tab3")
    page.locator("[data-app]").first.click()
    panel = page.frame_locator("#resultFrame")
    panel.locator(".banner").wait_for()
    text = panel.locator("#out").inner_text()
    record("officer panel shows not met, to check and met",
           "Not met (1)" in text and "For you to check (1)" in text and "Met (2)" in text)
    record("officer panel says nothing was refused", "Nothing was refused" in text)
    panel.locator("input[data-rule]").first.check()
    panel.locator("#toComments").click()
    page.wait_for_function("document.getElementById('comments').value.length > 0", timeout=5000)
    comments = page.input_value("#comments")
    record("summary goes into the host's comment box",
           "Checked by me" in comments and "v2" in comments, comments.replace("\n", " | ")[:120])
    height = page.evaluate("document.getElementById('resultFrame').getBoundingClientRect().height")
    record("panel frame resized to its content", height > 400, f"{height:.0f}px")

    # Block not reachable: the optional step is skipped and nothing is kept; the officer sees "not checked".
    page.click("#tab1")
    page.check("input[name=mode][value=FLAG]")
    record("events use generated action codes, not SUBMIT", '"action": "ACTION_1"' in page.inner_text("#cfg"))
    page.click("#tab2")
    page.get_by_role("button", name="A grandson can work").click()
    page.check("#blockDown")
    page.click("#submitApp")
    page.locator("#submitOut").filter(has_text="Not checked").wait_for()
    page.uncheck("#blockDown")
    page.click("#tab3")
    page.locator("[data-app]").last.click()
    panel = page.frame_locator("#resultFrame")
    panel.locator(".b-NOT_CHECKED").wait_for()
    text = panel.locator("#out").inner_text()
    record("block down: officer sees 'not checked', not 'not eligible'",
           "Not checked at this step" in text and "Flagged" not in text and "Not met" not in text)
    page.wait_for_timeout(600)
    small = page.evaluate("document.getElementById('resultFrame').getBoundingClientRect().height")
    record("panel frame shrinks to a short panel", small < 400, f"{small:.0f}px")
    panel.locator("#checkNow").click()
    panel.locator(".banner.b-NOT_ELIGIBLE").wait_for()
    record("block down: officer can still check now, marked as guidance", "no stored result" in panel.locator("#out").inner_text())

    # Portuguese.
    page.goto(base + "/ui/rules.html?tenant=DEMO&ruleSet=MZ_ANIMAL_MOVEMENT_ELIGIBILITY&lang=pt", wait_until="networkidle")
    page.locator(".rulecard").first.wait_for()
    record("rule screen in Portuguese", "Regras de elegibilidade" in page.inner_text("#hTitle")
           and "Cada publicação" in page.inner_text("#pubNote"))
    record("no script errors on the pages", not errors, "; ".join(errors)[:200])


HOST = """<!doctype html><html><body><iframe id="f" src="{src}" style="width:600px;height:400px"></iframe>
<script>
window.got = [];
window.addEventListener('message', e => {{ window.got.push(e.data && e.data.type); }});
const result = {{ outcome: 'NOT_ELIGIBLE', ruleSet: {{ code: 'X', version: 1 }}, checkedAt: null,
  results: [{{ ruleId: 'R1', outcome: 'FAIL', label: 'Origin test rule', kind: 'ANSWER' }}] }};
// Sends the context whether or not the screen said it is ready: an unlisted origin must still be ignored.
setInterval(() => document.getElementById('f').contentWindow.postMessage(
  {{ type: 'ELIGIBILITY_CONTEXT', data: {{ tenantId: 'DEMO', locale: 'en', result: {{ eligibility: result }} }} }}, '*'), 300);
</script></body></html>"""


def serve_host(port, host_port):
    """A real, separate web server on another port, so the host page has a truly different origin."""
    import http.server
    import threading
    page = HOST.format(src=f"http://127.0.0.1:{port}/eligibility/ui/result.html").encode("utf-8")

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "text/html")
            self.send_header("Content-Length", str(len(page)))
            self.end_headers()
            self.wfile.write(page)

        def log_message(self, *args):
            pass

    server = http.server.ThreadingHTTPServer(("127.0.0.1", host_port), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def other_origin(page, port, host_port, allowed):
    """A host on http://127.0.0.1:<host_port> (another origin) frames the block's result screen."""
    page.goto(f"http://127.0.0.1:{host_port}/")
    page.wait_for_timeout(3000)
    frame = page.frame_locator("#f")
    ready = "ELIGIBILITY_READY" in page.evaluate("window.got")
    if allowed:
        frame.locator("#out").wait_for(timeout=15000)
        shown = "Origin test rule" in frame.locator("#out").inner_text()
        record("allowed other origin: screen says ready and shows the context", shown and ready, f"ready={ready}")
    else:
        # The frame-ancestors header: the browser refuses to show the screen inside an unlisted host at all.
        loaded = frame.locator("#out").count() > 0
        record("unlisted origin: the browser does not show the screen in its frame", not loaded)
        record("unlisted origin: screen does not say ready to it", not ready)


def main():
    if not JAVA:
        raise SystemExit("Java 25 not found: install it or set JAVA_HOME")
    if not JARS:
        raise SystemExit("Build the service first: ./mvnw package")
    port = free_port()
    host_port = free_port()
    host = serve_host(port, host_port)
    with tempfile.TemporaryDirectory() as tmp:
        proc = start(port, pathlib.Path(tmp) / "run1")
        try:
            with sync_playwright() as p:
                b = p.chromium.launch()
                page = b.new_page(viewport={"width": 1366, "height": 900})
                journey(page, f"http://127.0.0.1:{port}/eligibility")
                editing_keeps_the_rule(page, f"http://127.0.0.1:{port}/eligibility")
                other_origin(b.new_page(), port, host_port, allowed=False)
                b.close()
        finally:
            stop(proc)
        proc = start(port, pathlib.Path(tmp) / "run2", origins=f"http://127.0.0.1:{host_port}")
        try:
            with sync_playwright() as p:
                b = p.chromium.launch()
                other_origin(b.new_page(), port, host_port, allowed=True)
                b.close()
        finally:
            stop(proc)
    host.shutdown()
    passed = sum(r["pass"] for r in results)
    print(f"\n{passed} of {len(results)} checks passed")
    sys.exit(0 if passed == len(results) else 1)


if __name__ == "__main__":
    main()
