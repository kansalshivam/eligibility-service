"""Puts the rule set schema and your rule sets into MDMS v2. Needs Python 3.9+, nothing else.

    MDMS_URL=https://your-host TENANT_ID=YOUR_ACCOUNT TOKEN=your-token python deploy/mdms/load.py my-rules.json

Each file holds one rule set. Run it without files to add only the schema. What is already there is left as it is:
to change rules, raise "version" in the file and run it again.
"""
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request

SCHEMA = json.loads((pathlib.Path(__file__).parent / "Eligibility.RuleSet.schema.json").read_text(encoding="utf-8"))


def need(name):
    value = os.environ.get(name, "").strip()
    if not value:
        sys.exit(f"Set {name} first.")
    return value


def post(path, body, what):
    headers = {"Content-Type": "application/json", "X-Tenant-ID": TENANT,
               "X-Client-ID": os.environ.get("CLIENT_ID", "eligibility-service"),
               "X-User-ID": os.environ.get("USER_ID", "eligibility-service")}
    if os.environ.get("TOKEN"):
        headers["Authorization"] = "Bearer " + os.environ["TOKEN"]
    request = urllib.request.Request(URL + path, json.dumps(body).encode("utf-8"), headers, method="POST")
    try:
        urllib.request.urlopen(request, timeout=30).close()
        print("added:", what)
    except urllib.error.HTTPError as e:
        answer = e.read().decode("utf-8", "replace")
        if "DUPLICATE" in answer.upper():
            print("already there:", what)
        else:
            sys.exit(f"{what}: MDMS answered {e.code}: {answer[:500]}")
    except urllib.error.URLError as e:
        sys.exit(f"MDMS could not be reached at {URL}: {e.reason}")


URL = need("MDMS_URL").rstrip("/")
TENANT = need("TENANT_ID")
rule_sets = [json.loads(pathlib.Path(f).read_text(encoding="utf-8")) for f in sys.argv[1:]]

post("/mdms-v2/v1/schema", {"SchemaDefinition": {**SCHEMA, "tenantId": TENANT}}, "schema " + SCHEMA["code"])
for rule_set in rule_sets:
    post("/mdms-v2/v2", {"Mdms": [{"tenantId": TENANT, "schemaCode": SCHEMA["code"], "data": rule_set, "isActive": True}]},
         f"{rule_set['code']} version {rule_set['version']}")
