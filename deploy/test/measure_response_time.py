"""Measures how fast the Studio plug-in endpoint answers, on this machine, with the stand-in registry.

    python -I deploy/test/measure_response_time.py     (after ./mvnw package; needs JAVA_HOME)

Starts the built jar on a free local port, warms it up, then times plug-in calls one at a time and with several
callers at once. Writes deploy/test/response_times.json. What it does NOT measure: network between Studio and the
block, and the time a real registry or LnP takes to answer (those add to the totals here; each look-up waits at most
REGISTRY_TIMEOUT, default 3 s, and then counts as "an officer checks").
"""
import concurrent.futures
import json
import os
import pathlib
import platform
import statistics
import sys
import time
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import run_ui_test as svc  # reuses start/stop/free_port

HERE = pathlib.Path(__file__).resolve().parent

CASES = {
    "licence, eligible (form answers only)": {
        "context": {"tenantId": "SKMZ1", "serviceCode": "CASHEW", "action": "SUBMIT"},
        "config": {"locale": "en"},
        "application": {"serviceDetails": {"raisedDryStorage": "YES", "calibratedScales": "YES", "traceabilityRecordsKept": "YES"}}},
    "licence, not eligible, flagged (registry look-ups)": {
        "context": {"tenantId": "SKMZ1", "serviceCode": "ANIMAL_MOVEMENT", "action": "SUBMIT"},
        "config": {"locale": "en"},
        "application": {"serviceDetails": {"movementCategory": {"selected": ["slaughter.cattle"]}, "originDistrict": "TEST_DISTRICT_RESTRICTED",
                                           "fromRestrictedZone": "NO", "movementDate": "2026-12-05", "transporterType": "COMMERCIAL_TRANSPORTER",
                                           "transporterRegNo": "MZ-TR-0001", "destinationPremisesType": "SLAUGHTERHOUSE",
                                           "destinationEstablishmentRegNo": "MZ-SH-0001"}}},
    "benefit, household list + registry": {
        "context": {"tenantId": "SKMZ1", "serviceCode": "EXAMPLE_PSSB_IDOSOS", "action": "SUBMIT"},
        "config": {"locale": "pt"},
        "application": {"serviceDetails": {"applicantDateOfBirth": "1950-03-10", "householdRegistryId": "MZ-HH-0001",
                                           "householdMembers": [{"ableToWork": False}, {"ableToWork": True}]}}},
}


def call(url, body):
    data = json.dumps(body).encode()
    req = urllib.request.Request(url, data=data, method="POST", headers={"Content-Type": "application/json"})
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            r.read()
            code = r.status
    except urllib.error.HTTPError as e:
        e.read()
        code = e.code
    return (time.perf_counter() - t0) * 1000, code


def pct(values, p):
    s = sorted(values)
    return round(s[min(len(s) - 1, int(round(p / 100 * (len(s) - 1))))], 2)


def main():
    port = svc.free_port()
    url = f"http://127.0.0.1:{port}/eligibility/v1/studio/_plugin"
    proc = svc.start(port, HERE / "_tmp_publish_unused")
    out = {"machine": f"{platform.system()} {platform.machine()}, {os.cpu_count()} cores", "jar": svc.JAR.name,
           "note": "local, stand-in registry, no network between host and block", "cases": {}}
    try:
        for body in CASES.values():
            for _ in range(300):
                call(url, body)
        for name, body in CASES.items():
            times, codes = [], set()
            for _ in range(500):
                ms, code = call(url, body)
                times.append(ms)
                codes.add(code)
            out["cases"][name] = {"calls": len(times), "http": sorted(codes), "p50_ms": pct(times, 50),
                                  "p95_ms": pct(times, 95), "p99_ms": pct(times, 99), "mean_ms": round(statistics.mean(times), 2)}
            print(name, out["cases"][name], flush=True)
        body = CASES["benefit, household list + registry"]
        t0 = time.perf_counter()
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            results = list(pool.map(lambda _: call(url, body), range(2000)))
        wall = time.perf_counter() - t0
        times = [r[0] for r in results]
        out["eight_callers_at_once"] = {"calls": len(times), "errors": sum(1 for r in results if r[1] != 200),
                                        "per_second": round(len(times) / wall), "p50_ms": pct(times, 50), "p95_ms": pct(times, 95)}
        print("8 callers at once", out["eight_callers_at_once"], flush=True)
    finally:
        svc.stop(proc)
    (HERE / "response_times.json").write_text(json.dumps(out, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
