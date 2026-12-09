"""Installs the Helm chart into a local Kubernetes (kind) and checks it. Needs Docker, kind, kubectl and Helm.

    python tests/kubernetes_test.py

- Creates the kind cluster "eligibility-test" if it is missing. Remove it later: kind delete cluster --name eligibility-test
- Builds the image and loads it into kind. Nothing is pushed.
- Adds what a DIGIT cluster already has: the namespace egov and the config map egov-service-host.
- Checks that the chart refuses to install while no pods are named as allowed callers (the NetworkPolicy).
- First installs with the chart's own settings (rules from MDMS) while MDMS is missing: the plug-in must still answer.
- Then installs with the example rules and made-up records, and checks: health, APIs, screens and their frame header,
  publishing off until roles are set, that the NetworkPolicy lets in a listed pod and keeps out another, two replicas,
  a killed pod, upgrade and rollback. Exit code 1 if any check fails.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

SERVICE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def tool(name):
    return shutil.which(name) or sys.exit(f"{name} not found: install it first")


DOCKER, KIND, KUBECTL, HELM = tool("docker"), tool("kind"), tool("kubectl"), tool("helm")
CLUSTER = "eligibility-test"
CTX = ["--context", f"kind-{CLUSTER}"]
CHART = os.path.join(SERVICE, "deploy", "helm", "eligibility-service")
with open(os.path.join(CHART, "Chart.yaml"), encoding="utf-8") as chart_file:
    VERSION = re.search(r'appVersion: "(.+)"', chart_file.read())[1]
IMAGE = f"egovio/eligibility-service:{VERSION}"
NS = "egov"
PORT = 18611
BASE = f"http://127.0.0.1:{PORT}/eligibility"
results = []


def run(cmd, check=True, timeout=600, **kw):
    r = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout, **kw)
    if check and r.returncode != 0:
        raise RuntimeError(f"{' '.join(cmd[:4])} failed: {(r.stderr or r.stdout)[-1500:]}")
    return r


def record(name, ok, detail=""):
    results.append({"check": name, "ok": bool(ok), "detail": detail})
    print(("PASS " if ok else "FAIL ") + name + (f"  ({detail})" if detail else ""), flush=True)


def kubectl(*args, **kw):
    return run([KUBECTL, *CTX, *args], **kw)


def http(method, path, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method,
                                 headers={"Content-Type": "application/json", **(headers or {})})
    def parse(raw):
        try:
            return json.loads(raw or "null")
        except ValueError:
            return raw  # a page or script, not JSON
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, parse(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, parse(e.read().decode("utf-8"))


def wait_http(seconds=90):
    end = time.time() + seconds
    while time.time() < end:
        try:
            s, _ = http("GET", "/actuator/health")
            if s == 200:
                return True
        except Exception:
            pass
        time.sleep(2)
    return False


def port_forward():
    return subprocess.Popen([KUBECTL, *CTX, "-n", NS, "port-forward", "svc/eligibility-service", f"{PORT}:8080"],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


CLUSTER_VALUES = """
global:
  containerRegistry: egovio
  domain: eligibility-test.local
networkPolicy:
  allowFrom:
    - podLabels: { app: test-caller }
uiAllowedHostOrigins: "https://studio.eligibility-test.local"
"""
TEST_VALUES = CLUSTER_VALUES + """
extraEnv:
  app: |
    - name: ELIGIBILITY_STORE
      value: "file"
    - name: REGISTRY_MODE
      value: "standin"
"""

GOOD = {"serviceCode": "ANIMAL_MOVEMENT", "mode": "SUBMIT", "locale": "en", "answers": {
    "movementCategory": {"selected": ["slaughter.cattle"]}, "originDistrict": "D1", "fromRestrictedZone": "NO",
    "movementDate": "2026-12-05", "transporterType": "COMMERCIAL_TRANSPORTER", "transporterRegNo": "MZ-TR-0001",
    "destinationPremisesType": "SLAUGHTERHOUSE", "destinationEstablishmentRegNo": "MZ-SH-0001"}}


def headers_of(path):
    with urllib.request.urlopen(BASE + path, timeout=10) as r:
        return dict(r.headers)


def from_pod(name, labels):
    """Asks the service's health address from a short-lived pod with the given labels; True if it answered."""
    kubectl("-n", NS, "delete", "pod", name, "--ignore-not-found", "--wait=true", timeout=120)
    kubectl("-n", NS, "run", name, f"--image={IMAGE}", "--image-pull-policy=IfNotPresent", "--restart=Never",
            f"--labels={labels}", "--command", "--", "wget", "-q", "-O", "-", "-T", "5",
            "http://eligibility-service:8080/eligibility/actuator/health")
    end = time.time() + 120
    phase = ""
    while time.time() < end:
        phase = kubectl("-n", NS, "get", "pod", name, "-o", "jsonpath={.status.phase}").stdout.strip()
        if phase in ("Succeeded", "Failed"):
            break
        time.sleep(2)
    kubectl("-n", NS, "delete", "pod", name, "--ignore-not-found", "--wait=false")
    return phase == "Succeeded"


def api_checks(label):
    s, r = http("POST", "/v1/_check", GOOD, {"X-Tenant-ID": "DEMO"})
    outcomes = {x["ruleId"]: x["outcome"] for x in (r or {}).get("results", [])} if s == 200 else {}
    record(f"{label}: check at submit", s == 200 and r["outcome"] == "NEEDS_CHECK"
           and outcomes.get("R3B_SLAUGHTERHOUSE_REGISTERED") == "PASS" and outcomes.get("R4_TRANSPORTER_REGISTERED") == "PASS",
           f"status {s}, outcome {(r or {}).get('outcome')}")
    bad = json.loads(json.dumps(GOOD))
    bad["answers"]["fromRestrictedZone"] = "YES"
    s, r = http("POST", "/v1/_check", bad, {"X-Tenant-ID": "DEMO"})
    record(f"{label}: not eligible with reason", s == 200 and r["outcome"] == "NOT_ELIGIBLE",
           f"outcome {(r or {}).get('outcome')}")
    s, r = http("POST", "/v1/studio/_plugin", {"context": {"tenantId": "DEMO", "serviceCode": "ANIMAL_MOVEMENT",
                                                           "action": "SUBMIT", "triggeredBy": "ON_ACTION"},
                                               "config": {}, "application": {"serviceDetails": bad["answers"]}})
    record(f"{label}: Studio plug-in flags for the officer by default", s == 200 and r["status"] == "SUCCESS"
           and r["data"]["flaggedForOfficer"] is True and r["data"]["reasons"], f"http {s}, status {(r or {}).get('status')}")
    s, r = http("POST", "/v1/studio/_plugin", {"context": {"tenantId": "DEMO", "serviceCode": "ANIMAL_MOVEMENT",
                                                           "action": "SUBMIT", "triggeredBy": "ON_ACTION"},
                                               "config": {"mode": "STOP"}, "application": {"serviceDetails": bad["answers"]}})
    record(f"{label}: Studio plug-in stops the action in stop mode", s == 422 and r["status"] == "FAILURE" and r["reasons"]
           and list(r)[0] == "message", f"http {s}, status {(r or {}).get('status')}")
    s, r = http("GET", "/v1/info")
    record(f"{label}: block info (contract 1.1, screens, budget, step modes)", s == 200 and r["contractVersion"] == "1.1"
           and len(r["screens"]) == 2 and r["lookupBudgetMs"] == 2500 and r["recommendedTimeoutMs"] == 5000
           and [m["required"] for m in r["stepModes"]] == [False, True], f"status {s}")
    record(f"{label}: publishing is off (file store, no folder, no roles)", s == 200 and r["canPublish"] is False,
           (r or {}).get("publishNote", ""))
    for page in ("/ui/rules.html", "/ui/result.html", "/ui/block.js"):
        s, _ = http("GET", page)
        record(f"{label}: block screen served {page}", s == 200, f"status {s}")
    csp = headers_of("/ui/rules.html").get("Content-Security-Policy", "")
    record(f"{label}: screens may be framed only by the listed origin",
           csp.startswith("frame-ancestors 'self' https://studio.eligibility-test.local;"), csp)
    s, r = http("GET", "/v1/rulesets", headers={"X-Tenant-ID": "DEMO"})
    record(f"{label}: the 4 example rule sets are loaded", s == 200 and len(r) == 4, f"{len(r) if isinstance(r, list) else r}")
    s, r = http("POST", "/v1/_check", {"answers": {}}, {})
    record(f"{label}: missing tenant header is a 400", s == 400, f"status {s}")


def main():
    clusters = run([KIND, "get", "clusters"]).stdout.split()
    if CLUSTER not in clusters:
        print("creating kind cluster", CLUSTER, flush=True)
        run([KIND, "create", "cluster", "--name", CLUSTER, "--wait", "120s"], timeout=900)
    record("cluster ready", True, CLUSTER)

    run([DOCKER, "build", "-t", IMAGE, SERVICE], timeout=900)
    run([KIND, "load", "docker-image", IMAGE, "--name", CLUSTER], timeout=600)
    record("image built locally and loaded (not pushed)", True, IMAGE)

    # Start from a clean release: with the same image tag, an existing release keeps its old pods (and the old
    # image) running, so a reused cluster would test yesterday's build.
    run([HELM, "--kube-context", f"kind-{CLUSTER}", "uninstall", "eligibility-service", "-n", NS, "--wait"],
        timeout=300, check=False)
    kubectl("create", "namespace", NS, check=False)
    kubectl("-n", NS, "create", "configmap", "egov-service-host",
            "--from-literal=mdms-v2=http://mdms-v2.egov:8080/", "--from-literal=registry=http://registry.egov:8080/",
            check=False)
    folder = tempfile.mkdtemp()
    values, cluster_values = os.path.join(folder, "test.yaml"), os.path.join(folder, "cluster.yaml")
    with open(values, "w", encoding="utf-8") as f:
        f.write(TEST_VALUES)
    with open(cluster_values, "w", encoding="utf-8") as f:
        f.write(CLUSTER_VALUES)

    run([HELM, "dependency", "update", CHART], timeout=300)
    refused = run([HELM, "template", "eligibility-service", CHART], check=False)
    record("chart refuses to install with no allowed callers named", refused.returncode != 0
           and "networkPolicy.allowFrom is empty" in refused.stderr, refused.stderr.strip()[:120])
    run([HELM, "--kube-context", f"kind-{CLUSTER}", "upgrade", "--install", "eligibility-service", CHART,
         "-n", NS, "-f", cluster_values, "--wait", "--timeout", "180s"], timeout=400)
    pf = port_forward()
    try:
        record("the chart's own settings: service is up", wait_http())
        s, r = http("POST", "/v1/studio/_plugin", {"context": {"tenantId": "DEMO", "serviceCode": "CASHEW"}, "application": {}})
        record("MDMS missing: the plug-in still answers, not checked", s == 200 and r["data"]["outcome"] == "NOT_CHECKED"
               and r["data"]["error"] == "ELIGIBILITY_RULES_UNAVAILABLE", f"http {s}")
        s, r = http("GET", "/v1/info")
        record("the chart's own settings: publishing off until roles are set", s == 200 and r["canPublish"] is False
               and "PUBLISH_ROLES" in r["publishNote"], (r or {}).get("publishNote", ""))
        s, r = http("POST", "/v1/rulesets/_publish", {"ruleSet": {"code": "X"}}, {"X-Tenant-ID": "DEMO"})
        record("the chart's own settings: a publish is refused", s == 409
               and r["Errors"][0]["code"] == "ELIGIBILITY_PUBLISH_OFF", f"http {s}")
    finally:
        pf.kill()

    run([HELM, "--kube-context", f"kind-{CLUSTER}", "upgrade", "--install", "eligibility-service", CHART,
         "-n", NS, "-f", values, "--wait", "--timeout", "180s"], timeout=400)
    kubectl("-n", NS, "rollout", "status", "deployment/eligibility-service", "--timeout=180s", timeout=240)
    record("helm install", True)

    dep = json.loads(kubectl("-n", NS, "get", "deployment", "eligibility-service", "-o", "json").stdout)
    c = dep["spec"]["template"]["spec"]["containers"][0]
    env = {e["name"]: e for e in c.get("env", [])}
    record("image from chart appVersion", c["image"] == IMAGE, c["image"])
    record("MDMS and registry hosts from egov-service-host",
           env.get("MDMS_SERVICE_HOST", {}).get("valueFrom", {}).get("configMapKeyRef", {}).get("key") == "mdms-v2"
           and env.get("REGISTRY_SERVICE_HOST", {}).get("valueFrom", {}).get("configMapKeyRef", {}).get("key") == "registry")
    record("test override wins (file store, stand-in registry)",
           env.get("ELIGIBILITY_STORE", {}).get("value") == "file" and env.get("REGISTRY_MODE", {}).get("value") == "standin")
    record("liveness and readiness probes set", bool(c.get("livenessProbe")) and bool(c.get("readinessProbe")))
    pol = json.loads(kubectl("-n", NS, "get", "networkpolicy", "eligibility-service", "-o", "json").stdout)
    record("NetworkPolicy installed for the service's pods",
           pol["spec"]["podSelector"]["matchLabels"] == {"app": "eligibility-service"}
           and pol["spec"]["ingress"][0]["from"][0]["podSelector"]["matchLabels"] == {"app": "test-caller"})
    record("a listed pod can call the service", from_pod("np-listed", "app=test-caller"))
    record("an unlisted pod cannot call the service", not from_pod("np-unlisted", "app=someone-else"))

    pf = port_forward()
    try:
        record("service answers through the cluster", wait_http())
        api_checks("1 replica")

        kubectl("-n", NS, "scale", "deployment/eligibility-service", "--replicas=2")
        kubectl("-n", NS, "rollout", "status", "deployment/eligibility-service", "--timeout=180s", timeout=240)
        record("scaled to 2 replicas", True)
        pods = kubectl("-n", NS, "get", "pods", "-l", "app=eligibility-service", "-o",
                       "jsonpath={.items[*].metadata.name}").stdout.split()
        kubectl("-n", NS, "delete", "pod", pods[0], "--wait=false")
        pf.kill()
        time.sleep(3)
        pf = port_forward()
        ok = wait_http()
        record("still answers after a pod is killed", ok)
        api_checks("after pod kill")

        run([HELM, "--kube-context", f"kind-{CLUSTER}", "upgrade", "eligibility-service", CHART, "-n", NS,
             "-f", values, "--set", "replicas=1", "--wait", "--timeout", "180s"], timeout=400)
        run([HELM, "--kube-context", f"kind-{CLUSTER}", "rollback", "eligibility-service", "-n", NS,
             "--wait", "--timeout", "180s"], timeout=400)
        record("helm upgrade and rollback", True)
        pf.kill()
        time.sleep(3)
        pf = port_forward()
        record("answers after rollback", wait_http())
        api_checks("after rollback")
    finally:
        pf.kill()

    passed = sum(r["ok"] for r in results)
    print(f"\n{passed} of {len(results)} checks passed", flush=True)
    sys.exit(0 if passed == len(results) else 1)


if __name__ == "__main__":
    main()
