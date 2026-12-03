# eligibility-service

The **eligibility building block** for DIGIT 3.0: one service that both **LnP** (licences) and **DIGIT Studio**
(any service built without code) can use to answer *"does this applicant qualify, and if not, why?"*

Status: **v0.2.0, built and tested locally. Not deployed, not pushed, not merged anywhere.** For review first.

Agreed first use (product team, 30 Nov): DIGIT Studio first; the check runs after submit on the data the applicant
submitted; a failed check is a **flag for the officer**, nothing is refused; name, phone and email are never used.

**The block's own screens** (no screens are built into the host product):
- `/eligibility/ui/rules.html`: the service designer writes, tries and publishes rules (full screen).
- `/eligibility/ui/result.html`: the officer sees one application's result (panel on the application page).
- `/eligibility/demo/index.html`: a stand-in host that shows the whole journey (designer → applicant → officer).
How a host shows the screens: `integration/studio/README.md`.

## What it does
- Each service (an LnP licence type or a Studio service) has a **rule set**.
- Each rule is one of three kinds:
  - **ANSWER**: a condition on the applicant's answers ("purpose is slaughter → destination is a slaughterhouse");
  - **RECORD**: a yes/no question to the system that owns the fact: the DIGIT 3.0 Registry ("is this transporter
    registration active on the movement date?") or LnP itself for licences it issued ("is this fertiliser operator
    licence approved and valid?", schema `lnp:<TYPE>`); the block reads the matching records only to decide yes or
    no, keeps nothing, and returns only the answer;
  - **PERSON**: cannot be checked by a system; always goes to an officer.
- The answer is **ELIGIBLE**, **NOT_ELIGIBLE** or **NEEDS_CHECK** ("a person needs to check"), with each rule's
  result, a plain reason, the next step, and which facts were used (names and sources, never values).
- **When it runs:** at any workflow action the host picks (first use: after submit). The host stores the result with
  the application. (A `PRECHECK` mode for checking before applying exists, guidance only, but is not part of the agreed
  first use.)
- A missing answer, a wrong value or a registry that can't be reached gives **NEEDS_CHECK**, never a silent yes or no.
- **Calculated values and lists:** age from a date of birth, days since or until a date, count and sum over a list,
  and conditions on any or every item of a list (household members, animals, products).
- English, Portuguese and French for the service's own messages; rule text in whatever languages the rule set has.
- **Rule editor** (in the demo): edit a rule set, see errors and warnings as you type, add a rule from a small form,
  and try the draft on sample answers (guidance only). **Officer view**: open points first, as a checklist with
  sources.

## What's in the box
| Path | What |
|---|---|
| `src/main/java/.../engine` | Rules engine, condition evaluator (14 operators, 5 calculations, list conditions, three-valued), rule-set validator |
| `src/main/java/.../facts` | DIGIT 3.0 Registry client (`/registry/v3/{schema}/data/_search`) and a local stand-in |
| `src/main/java/.../store` | Rule sets from MDMS v2 (`Eligibility.RuleSet`) or JSON files |
| `src/main/java/.../api`, `.../studio` | HTTP API and the DIGIT Studio plug-in endpoint |
| `src/main/resources/rulesets/` | **29 rule sets, one per Mozambique licence type** (114 eligibility lines), plus `examples/PSSB_IDOSOS.json`: a Studio benefit example (old-age social subsidy, criteria as publicly reported; for review) |
| `src/main/resources/static/demo/` | Demo page: check before applying / at submit / as Studio's plug-in, officer view, rule editor, EN/PT |
| `integration/lnp/`, `integration/studio/` | How LnP and Studio would call it (proposed, off by default) |
| `deploy/helm/eligibility-service/` | Helm chart on the DIGIT 3.0 common chart (same pattern as Studio's calculator) |
| `deploy/mdms/Eligibility.RuleSet.schema.json` | MDMS v2 schema for rule sets |
| `deploy/test/run_k8s_test.py` | Kubernetes (kind) install test |
| `docs/openapi.yaml` | API contract |
| `docs/Design, safety and tests.md` | Architecture, decisions, threat model, privacy note, test results |
| `docs/How to write eligibility rules.md` | Plain guide for admins, Studio designers and partners |
| `docs/Mozambique templates - eligibility lines.md` | Every licence's eligibility lines and how each is checked |
| `tools/templates_to_rulesets.py`, `tools/add_questions.py` | Generate rule sets and questions from the templates |

## Run it locally
```
set JAVA_HOME=C:\Program Files\Microsoft\jdk-25.0.4.101-hotspot
mvnw -DskipTests package
java -jar target\eligibility-service-0.2.0.jar --server.port=8099
```
Demo: http://127.0.0.1:8099/eligibility/demo/index.html (stand-in host; local test data; registry records are stand-ins).
Rule checker page: `/eligibility/demo/checker.html`. To try publishing locally, set `ELIGIBILITY_PUBLISH_DIR` to a folder.

Try a check:
```
curl -X POST http://127.0.0.1:8099/eligibility/v1/_check -H "X-Tenant-ID: SKMZ1" -H "Content-Type: application/json" ^
  -d "{\"serviceCode\":\"CASHEW\",\"locale\":\"pt\",\"answers\":{\"raisedDryStorage\":\"YES\",\"calibratedScales\":\"NO\",\"traceabilityRecordsKept\":\"YES\"}}"
```

## Tests
`mvnw test`: 74 tests (operators, calculations, list conditions, engine, all 29 rule sets against their real forms,
the benefit example, registry, LnP licence and MDMS contracts, API incl. draft try, Studio plug-in). `python -I deploy/test/run_k8s_test.py`: install and behaviour on Kubernetes.

## Settings
| Env | Default | Meaning |
|---|---|---|
| `ELIGIBILITY_STORE` | `file` | `file` (JSON rule sets) or `mdms` (MDMS v2) |
| `ELIGIBILITY_PUBLISH_DIR` | empty | Folder for rule sets published from the rule screen (file store). Empty: publishing off |
| `UI_ALLOWED_HOST_ORIGINS` | empty | Origins allowed to show the block's screens in a frame (e.g. the Studio app). Empty: own origin only |
| `MDMS_SERVICE_HOST` | `http://mdms-v2.egov:8080` | From `egov-service-host` key `mdms-v2` in the chart |
| `REGISTRY_MODE` | `standin` | `standin` (local only) or `digit` (DIGIT 3.0 Registry) |
| `REGISTRY_SERVICE_HOST` | `http://registry.egov:8080` | From `egov-service-host` key `registry` in the chart |
| `LNP_SERVICE_HOST` | `http://license-certificate.egov:8080` | LnP's certificate service, for licence checks |
| `REGISTRY_TIMEOUT`, `MDMS_TIMEOUT` | `3s`, `5s` | Technical waits, not policy |
| `LOOKUP_BUDGET` | `2500ms` | Total time all look-ups of one check may take; keep it well under the host's timeout for the plug-in call. Past it, the rest answer "an officer checks" |
No eligibility value (age, date, amount, period) is set by the service: every value comes from the rule set, written
from the law for that service.

## Regenerate the Mozambique rule sets
```
python -I tools\templates_to_rulesets.py ..\research\templates_task\templates src\main\resources\rulesets\mozambique "docs\Mozambique templates - eligibility lines.md"
python -I tools\add_questions.py ..\research\templates_task\templates src\main\resources\rulesets src\main\resources\rulesets\mozambique
```
