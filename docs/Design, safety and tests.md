# Eligibility service: design, safety and tests (v0.2.0, 1 Dec 2026)

Status: **built and tested on my machine and in a local Kubernetes cluster. Not deployed anywhere, not pushed, not
merged into any eGov repository.** Every claim below points at code or a test in this folder.

Document checklist followed (from my engineering skill, used as a checklist): architecture (item 42), high-level and
low-level design (43-44), decision records (45), API contract (47), threat model (48), privacy note (49), test
strategy (50). Not produced, on purpose: BRD/PRD (the product owner sets scope), numeric targets (none set by eGov).

## 1. What it is, in one paragraph
One small DIGIT 3.0 service. Each service (an LnP licence type or a Studio service) has a rule set. Given an
applicant's answers it says **eligible / not eligible / a person needs to check**, rule by rule, with the reason and
the next step. Rules are of three kinds: from the answers, from a registry (a yes/no question to the system that owns
the fact), or "an officer checks". It never stores personal data and never makes a silent decision.

## 2. Architecture (items 42-44)
```
 Citizen app / chat ──PRECHECK──┐                                   ┌─ Rule sets: MDMS v2 (Eligibility.RuleSet)
 LnP certificate-service ──SUBMIT─┼──► eligibility-service (stateless)┤    or JSON files (local)
 Studio public-service ──plug-in──┘     engine · validator · adapters └─ Facts: DIGIT 3.0 Registry v3 _search
                                                                          (caller's own token; reduced to yes/no)
```
| Part | Code | Job |
|---|---|---|
| Condition evaluator | `engine/ConditionEvaluator.java` | 14 operators, three-valued logic (true / false / unknown) |
| Engine | `engine/EligibilityEngine.java` | Per-rule outcome, overall outcome, reasons, facts used |
| Validator | `engine/RuleSetValidator.java` | Checks a rule set before publishing (and against the form) |
| Registry lookup | `facts/DigitRegistryLookup.java` | `POST /registry/v3/{schema}/data/_search`; any failure = "unavailable" |
| LnP licence lookup | `facts/LnpLicenceLookup.java` | "Holds a valid licence of type X": LnP's own search `POST /license/certificate-types/{type}/certificates/search`; valid = APPROVED and in date |
| Router | `facts/RoutingRecordLookup.java` | `lnp:<TYPE>` questions to LnP, all others to the Registry |
| Stand-in registry | `facts/StandInRecordLookup.java` | Local runs and tests only |
| Rule-set stores | `store/MdmsRuleSetStore.java`, `store/FileRuleSetStore.java` | MDMS v2 (live contract: `GET /mdms-v2/v2?schemaCode=`, X-Tenant-ID/X-Client-ID/X-User-ID) or files |
| API | `api/EligibilityController.java` | `_check`, `rulesets`, `rulesets/_validate`, `rulesets/_try`, `rulesets/{code}/_fields` |
| Studio adapter | `studio/StudioPluginController.java` | Studio plug-in contract → SUCCESS, or a block (HTTP 422 by default, or `status: FAILURE`) with `data.reasons` |
| Fields needed | `engine/FieldsNeeded.java` | The answers a rule set reads, each marked personal or not, for a caller that strips personal data |
| LnP adapter (proposed) | `integration/lnp/` | Layer 3.6 in LnP's apply chain; off by default |
| Demo | `src/main/resources/static/demo/index.html` | Check before applying, at submit, as Studio's plug-in; EN/PT |

**Overall outcome:** any rule FAIL (with `onFail: NOT_ELIGIBLE`) → NOT_ELIGIBLE; else any NEEDS_CHECK → NEEDS_CHECK;
else ELIGIBLE. **Per rule:** `when` false → NOT_APPLICABLE; `when` unknown → NEEDS_CHECK; PERSON → NEEDS_CHECK;
ANSWER → PASS/FAIL/NEEDS_CHECK; RECORD → asks the registry (FOUND/NOT_FOUND/UNAVAILABLE), compared with
`require: EXISTS | NOT_EXISTS`, active on `activeOn` (an answer date or today).

## 3. Decisions (item 45)
| # | Decision | Why |
|---|---|---|
| D1 | Three outcomes, never two | When a fact or a registry is missing, the honest answer is "a person checks" |
| D2 | Stateless; the caller stores the result | LnP and Studio already keep application records; no new database of personal data |
| D3 | Rule sets in MDMS v2, versioned (`x-unique: code + version`) | Both products already read MDMS; Studio stores services there |
| D4 | Operators = the ones Studio Display Logic and the LnP calculator already use, with inclusive/exclusive named explicitly | Designers learn nothing new; "1 to 5" can't be read two ways (a real LnP calculator bug found on 23 Nov) |
| D5 | Ask the owner for yes/no; return only the answer | eGov's own position on beneficiary eligibility; least data |
| D6 | Registry failure = NEEDS_CHECK | A down registry must never refuse or pass anyone |
| D7 | Two modes: PRECHECK (guidance only) and SUBMIT | A pre-check is advice; only the submit check counts |
| D8 | Studio via its existing generic plug-in framework | No change to Studio's runtime code; configuration + one added field (`reasons`) |
| D9 | Shallow rules (nesting > 3 is a warning) | Every result needs a cause a citizen can understand |
| D10 | Same rule format for 29 licence types, generated from the templates, upgraded line by line only where the form asks exactly that | Nothing invented; officer checks remain where the form can't tell |
| D11 | Licences LnP issued are facts too (`lnp:<TYPE>`), asked of LnP with the caller's own token | 13 Mozambique licences depend on another licence (operator → product, institution → programme); LnP decides what the caller may see, so only licences the applicant may rely on count |
| D12 | Security pins: Tomcat 11.0.25, Jackson 3.1.7 / 2.21.7 | First image scan found 4 critical (Tomcat 11.0.24) and 5 high (Jackson 3.1.5); same pins as citizen chat 0.1.3 |
| D13 | Calculations in the rule (`ageYears`, `daysSince`, `daysUntil`, `count`, `sum`), never a stored age or total | Laws say "60 or over", "within 30 days", "household income"; the form holds dates and lists; a stored age goes stale. A person is 60 on their 60th birthday |
| D14 | Conditions on list items (`anyItem`, `everyItem`); empty list: any = false, every = true; missing list or item answer = to check | Benefits and many licences judge a household, a herd or a product list, not one value |
| D15 | A draft rule set can be tried (`/v1/rulesets/_try`) but only ever as PRECHECK | Designers see the effect before publishing; a draft can never decide an application |
| D16 | A missing answer names the form's own question and says to answer it; the rule's "not met" next step is shown only when it was not met | Found in the browser review: raw field names and a misleading next step |
| D17 | Studio block answered as HTTP 422 by default (`blockAs: HTTP_ERROR`), `status: FAILURE` available (`blockAs: STATUS`) | Studio team, 30 Nov: today's public-service blocks a required step only on an HTTP error and ignores a FAILURE body; 422 blocks both today and after their fix |
| D18 | Reasons in `data.reasons` (Studio's proposed field), plus `message` and DIGIT `Errors` on a block | Studio team, 30 Nov: no reason field yet; the error body reaches the screen only as a raw message, so the message itself must read plainly |
| D19 | The plug-in reads explicit `inputs`; `/rulesets/{code}/_fields` lists what the rules read, personal ones marked | Studio strips applicant details before every plug-in call; it should pass only what the rules use, and whether personal fields may be passed is a product decision |
| D20 | "Not eligible" blocks or flags (`onNotEligible: BLOCK` / `FLAG`), per service | Open product question (block submit, or only flag for the officer); a setting, so the answer needs no code change |
| D21 | **Flag is the default** (`onNotEligible: FLAG`); stopping the action is a setting for later | Product team, 30 Nov: check after submit on submitted data, flag for the officer, "rejection is too bold" while the product is being tried out |
| D22 | Rules never read the applicant's name, phone or email: a rule set that does is refused at validation and publish; the plug-in and the check drop such answers at any depth; `applicants` is never read | Product team, 30 Nov (no name, phone, email; date of birth allowed). They say who a person is, not whether they qualify |
| D23 | A service pins the rule set version it was published with (`ruleSetVersion`); results carry code and version | Studio services are versioned; a past result must stay explainable after the rules change |
| D24 | The block ships its own screens: rules (designer, full screen) and result (officer, panel). A host shows them in a frame and talks to them by a few typed messages, only from allowed origins | Owner, 30 Nov: "design has to be bundled with the building block ... we can't have screens within our product". Studio's own preview already uses a frame and typed messages |
| D25 | Publishing from the rule screen always adds a new version and never changes one (file store with a publish folder). Publishing into MDMS from the screen is a next step; until then MDMS's own screen adds versions | Published versions must stay as they were; the MDMS write path on DIGIT 3.0 is not yet checked |
| D26 | `GET /v1/info`: block version, contract version, screens, allowed frame origins, whether publishing is on | A host checks what it is talking to; the start of version compatibility |
| D27 | Check-before-applying taken out of the demo and docs (endpoint kept, guidance only) | Product team, 30 Nov: account data is too thin before applying |
| D29 | Only the answers a rule set declares are used; everything else the host sends is dropped first | Studio forwards the whole application except applicants (Studio team review, 2 Dec) |
| D30 | The caller's access is read from the header or `requestInfo.authToken`, only for look-ups, with the user's id (`userInfo.uuid`); the user's name, mobile and email are never read or logged | Studio forwards the full requestInfo including the user's name, mobile and email (review, 2 Dec) |
| D31 | Flag mode answers HTTP 200 even when it cannot run (outcome `NOT_CHECKED`) | A failed optional step is only logged by Studio and leaves no record (review, 2 Dec) |
| D32 | One self-contained record per run (application, action, time, rule version, block version); the host keeps the history | An action can run again after send back or resubmit |
| D33 | `formMustMatch` turns "field not in the form" into an error, for the host's service publish | A renamed or removed field would otherwise leave a rule that can only say "officer checks" |
| D34 | A total time budget for the look-ups of one check (`LOOKUP_BUDGET`, default 2.5 s); past it, the rest answer "an officer checks" | Studio's plug-in call has no per-operation timeout yet (shared client, up to 60 s, reported 3 Dec); the block must answer well inside the short per-operation timeout proposed for Studio |
| D35 | The block validates its own step settings; an unreadable pinned version answers NOT_CHECKED, other bad values fall back to the safe choice and are reported in `data.settingsNotes` | Studio passes the saved settings unchanged and does not validate them (reported 3 Dec) |
| D28 | In flag mode the host step can be optional (`required: false`), so an outage of the block never stops an applicant | Flag-first means the block must never hold up an application; whether Studio keeps an optional step's answer is to confirm |

## 4. API contract (item 47)
`docs/openapi.yaml`. Errors in the DIGIT shape `{"Errors":[{code, message, description, params}]}`.

## 5. Threat model (item 48, STRIDE)
| Threat | Where | Control (code) |
|---|---|---|
| Spoofing a caller | All endpoints | Behind the DIGIT gateway (Kong), which authenticates; the registry re-checks the caller's own token (`DigitRegistryLookup` passes it unchanged) |
| Spoofing a plug-in host | Studio | Studio validates `PLUGIN_TRUSTED_HOSTS` before calling; this service must be added there explicitly |
| Tampering with rules | Rule sets | Stored in MDMS (role-controlled writes, versioned); validator blocks broken rule sets before publish |
| Tampering with a past decision | Results | Result carries rule-set code + version + time; LnP/Studio store it once at submit |
| Repudiation | Checks | Caller logs the stored result; this service logs registry failures without values |
| Information disclosure | Responses, logs | `factsUsed` names fields and sources only, never values (test `factsUsedNeverEchoValues`); registry logs name fields, not values; no personal data stored |
| Information disclosure via registry or LnP | RECORD rules | Matching records are read only to decide yes or no, then dropped; they are never logged, kept or returned; what may be read is decided by the registry or LnP with the caller's token |
| Denial of service | Registry, MDMS | Timeouts (technical, configurable); a slow registry gives NEEDS_CHECK (test `errorsAndTimeoutsAreUnavailableNeverAYesOrNo`) |
| Elevation of privilege | — | The service writes nothing anywhere |
| Wrong outcome from bad input | Engine | Missing or wrongly typed answers give NEEDS_CHECK, never PASS (tests in `ConditionEvaluatorTest`, `AllRuleSetsTest.anEmptyApplicationNeverComesOutEligible`) |

## 6. Privacy note (item 49)
- **Purpose:** decide eligibility for the service applied for, only.
- **Data received:** the application's answers the caller already holds; Studio strips applicant details before every
  plug-in call. No identity numbers are required by any rule shipped here.
- **Data stored:** none. No database. Logs carry no answer values.
- **Data returned:** outcomes, reasons, and which facts were used (names and sources, not values).
- **Third parties:** the registry that owns a fact, asked with the caller's own token. No AI model is involved.
- **Citizen rights:** the result shows which facts were used, so a citizen can say a fact is wrong (the officer path).
- **Retention:** follows the caller's application record.

## 7. Test strategy and results (item 50)
| Level | What | Where | Result |
|---|---|---|---|
| Unit | 14 operators, inclusive/exclusive bounds, dates, multi-select, three-valued all/any/not, wrong types; age on the birthday and one day short, days since/until, count and sum (with a missing item = unknown), any/every item incl. empty and missing lists | `ConditionEvaluatorTest` | 14/14 |
| Unit | Validator: structural errors, warnings, form fields read from nested schemas | `RuleSetValidatorTest` | 5/5 (incl. unknown function, sum without `of`, computed value without a comparison, `where` outside count, unknown item field) |
| Rules | Animal movement licence: every path (breeding, slaughter, ended registration, inactive transporter, restricted district by date, missing number, registry down, Portuguese, no values echoed) | `AnimalMovementRulesTest` | 13/13 |
| Rules | All 29 Mozambique rule sets: valid against each licence's real form; empty application never eligible; cashew, assessor, pesticide upgrades; licence chain (institution licence valid/suspended, operator licence valid/expired, water licence only when given) | `AllRuleSetsTest` | 10/10 (incl. the benefit example: age from date of birth, a household member able to work, lapsed poverty verification, missing date names the question) |
| Contract | LnP licence lookup against a fake LnP: search path, headers, body; APPROVED and in date only (EXPIRED, SUSPENDED, REVOKED, RENEWED, IN_PROGRESS, ended, not started, other number all fail); errors unavailable; routing | `LnpLicenceLookupTest` | 4/4 |
| Contract | DIGIT Registry client against a fake registry: request path, headers, body; active dates; 403, timeout, refused connection | `DigitRegistryLookupTest` | 4/4 |
| Contract | MDMS store against a fake mdms-v2 in the live response shape; inactive versions ignored; trailing-slash host | `MdmsRuleSetStoreTest` | 1/1 |
| API | Check, list/get, validate, errors, health, Studio plug-in (success, block with reason in Portuguese as HTTP 422 with message and Errors, block on open checks, no rules, block the contract way, flag instead of block, explicit inputs), fields list | `ApiTest` | 15/15 (incl. trying a draft: guidance only; a draft with errors refused) |
| Kubernetes | Real Helm chart on the DIGIT 3.0 common chart in kind: install, env from `egov-service-host`, probes, API through the cluster, 2 replicas, pod killed, upgrade, rollback | `deploy/test/run_k8s_test.py` → `k8s_results.json` | **42/42** (1 Dec, v0.2.0: adds flag by default, stop when set, block info, the screens served; 28 Nov v0.1.0: 27/27) |
| Browser | Demo page reviewed by me in English and Portuguese: examples, three modes, readable questions | manual | fixed 4 faults (raw field names, duplicate option names, "owner.:" punctuation, codes in the service list); 28 Nov review of the list input, officer view and rule editor fixed 4 more (editor screen did not hide the form, item fields shown raw, missing-answer reason named the field not the question, misleading next step on a missing answer) |
| Image scan | Trivy, critical and high, vulnerabilities and secrets | `deploy/test/trivy-report.txt` | 28 Nov: 4 critical, 5 high (Tomcat, Jackson) → pinned → 0/0. 1 Dec (v0.2.0): 3 high in the base image's OpenSSL (3.5.9-r1) → `apk upgrade` in the Dockerfile (r2) → **0 critical, 0 high, no secrets** |
| API | Publish (new versions only, never overwrite, per account, refused with errors or contact fields), publish off without a folder, block info | `PublishAndInfoTest`, `ApiTest` | 4/4 |
| API | Flag by default, block when set, any action (not only submit), pinned version, name/phone/email never used | `ApiTest` | 4 new |
| Browser | Stand-in host journey: designer opens the rule screen in a frame, edits, publishes v2 (host picks up the version); applicant submits (flagged; stopped with 422 when set to stop); officer panel shows not met / to check / met, tick box, summary into the host's comments; Portuguese | manual, 1 Dec | fixed 4 faults (list item fields named raw; false "field not in form" for list items; editing dropped the other language's text; publish note not translated) |
| Browser (automated) | Stand-in host journey: publish v2 and host picks it up; flagged; stopped with 422 when set; officer panel; summary to comments; frame resize; Portuguese; no script errors; a host on another origin is ignored, and served once allowed | `deploy/test/run_ui_test.py` → `ui_results.json` | **19/19** (2 Dec, incl. block not reachable and generated action codes) |
| Accessibility and phone width | Every control named, every button has text, text contrast at least 4.5:1, Tab reaches the main controls with visible focus, nothing off-screen at 375 px; rule screen and officer panel | `deploy/test/run_a11y_check.py` → `a11y_results.json` | **10/10** (2 Dec; fixed: the rule-set picker ran 140 px off a phone screen) |
| Speed | Plug-in endpoint, 500 calls per case one at a time, 2,000 with 8 callers; stand-in registry, no network | `deploy/test/measure_response_time.py` → `response_times.json` | median 5-14 ms, 95th percentile under 28 ms; 1,644 calls/s with 8 callers, 0 errors (2 Dec) |
| Totals | `mvnw test` | | **79/79** (3 Dec, v0.2.0 with the review changes) |
Not tested yet (needs access I don't have or a decision): the real MDMS, Registry and LnP licence search on test-lts (read-only test
planned only after sign-off), Studio's actual plug-in call (needs the Studio team to register the operation).

## 8. Open points (decided by others; each is a setting, not a blocker)
1. Which registry schemas hold the facts per country (slaughterhouses, transporters, restricted areas). Without them
   those rules answer "a person checks", which is today's situation, so nothing gets worse.
2. Studio: register the `ELIGIBILITY` operation, read `data.reasons`, store the result and rule version, and pass the
   fields from `/_fields` in `inputs` (whether personal ones may be passed: open, with the Studio team).
3. LnP: the apply hook and the `eligibility_result` column.
4. Default for open checks at submit: CONTINUE (to officer) or BLOCK. Set per service in config.
5. "Not eligible" at submit: BLOCK or FLAG for the officer (open, with the Studio team). Set per service in config.
