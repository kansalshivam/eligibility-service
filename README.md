# Eligibility service

Answers one question for any service on DIGIT: **does this applicant qualify, and if not, why?**
DIGIT Studio and LnP can call it. It checks the form's answers against the service's rules and gives a plain reason for each rule.

```
applicant submits  →  Studio or LnP  →  eligibility service  →  "not met: the applicant is under 60"  →  officer decides
                                          │        │
                                   rules (MDMS)   yes/no look-ups (DIGIT Registry, LnP licences)
```

- **It never refuses anyone by itself.** A failed check is a flag for the officer. Stopping the application is a setting, off by default.
- **It stores nothing about anyone.** There is no database. Name, phone and email are never used. An identity number, a home
  address or a health fact is used only when the rules give the reason and someone with an approver role publishes them.
- **It never guesses.** A missing answer or a register that is down means "an officer checks this", never yes or no.

## See it now

With Docker installed:

```
docker compose up --build
```

Open http://localhost:8080/eligibility/demo/index.html. It is a made-up product that shows the whole journey with made-up records:

1. **Designer sets it up:** press "Set up rules", change a rule, publish, close.
2. **Applicant submits:** press "A grandson can work", then "Submit application". It is submitted and flagged.
3. **Officer reviews:** open the application and see what is not met, what to check and what is met.

## Where is everything?

**Read only your part.** Product manager: this page down to here, and [one application](#what-happens-to-one-application).
DevOps: [set it up](#set-it-up-on-a-digit-cluster-in-5-steps) and [settings](#settings).
Frontend: [show the screens](#show-the-screens).
Developers: [Studio](#connect-it-to-digit-studio), [LnP](#connect-it-to-lnp), [APIs](#the-apis) and [code](#what-is-in-the-code).

| I want | Open |
|---|---|
| To write or change rules | [ADD-A-RULE.md](ADD-A-RULE.md), no coding |
| The APIs (Swagger) | [docs/eligibility-service.yaml](docs/eligibility-service.yaml), paste it into [editor.swagger.io](https://editor.swagger.io) |
| Example rules | [src/main/resources/rulesets](src/main/resources/rulesets), one file per service |
| The two screens (rules, officer's panel) | [src/main/resources/static/ui](src/main/resources/static/ui), plain HTML and JavaScript |
| The address Studio calls | [StudioPluginController.java](src/main/java/org/egov/eligibility/controller/StudioPluginController.java) |
| The other APIs | [EligibilityController.java](src/main/java/org/egov/eligibility/controller/EligibilityController.java) |
| How a rule is decided | [EligibilityEngine.java](src/main/java/org/egov/eligibility/engine/EligibilityEngine.java), [ConditionEvaluator.java](src/main/java/org/egov/eligibility/engine/ConditionEvaluator.java) |
| The look-ups in the Registry and LnP | [client](src/main/java/org/egov/eligibility/client) |
| To deploy it | [deploy/helm/eligibility-service](deploy/helm/eligibility-service) |
| To put rules into MDMS | [deploy/mdms/load.py](deploy/mdms/load.py) |
| What changed | [CHANGELOG.md](CHANGELOG.md) |
| The checks before a release | [docs/release-checklist.md](docs/release-checklist.md) |

## Set it up on a DIGIT cluster in 5 steps

**Collect these first:**

| What | Example |
|---|---|
| Your image registry | `your-registry` |
| Your cluster's domain | `your-host.org` |
| The web address of the product that shows the screens | `https://your-host.org` |
| An account (tenant) id | `YOUR_ACCOUNT` |
| A DIGIT token that may write to MDMS | `your-token` |
| The roles (Keycloak realm roles) that may publish rules, and those that may approve sensitive fields | on DIGIT Studio: `STUDIO_DESIGNER,STUDIO_ADMIN`; the approver role is your choice |
| Where logins come from: the token issuer without the realm | `https://your-host.org/keycloak/realms/` |
| The labels and namespaces of the pods that call the service: the gateway and Studio's public-service | on DIGIT 3.0: `app: kong` in `egov`, `app: public-service` in `studio`. Use the app label only, never a label many pods share |

The cluster must already have MDMS v2, the DIGIT Registry, the Kong gateway and the config map `egov-service-host` with the keys
`mdms-v2` and `registry`. LnP is needed only for rules about licences it issued.

**1. Build the image and push it.**

```
docker build -t your-registry/eligibility-service:0.2.4 .
docker push your-registry/eligibility-service:0.2.4
```

**2. Install it.** The chart uses DIGIT's common chart, like Studio's calculator service. The image tag is the chart's `appVersion`.
Put your values in a file, for example `my-values.yaml`:

```yaml
global:
  containerRegistry: your-registry
  domain: your-host.org
uiAllowedHostOrigins: "https://your-host.org"        # the product that shows the screens; exactly scheme://host
publishRoles: "STUDIO_DESIGNER,STUDIO_ADMIN"         # who may publish rules (Studio's designer roles); empty: nobody
sensitiveApproverRoles: "YOUR_APPROVER_ROLE"         # who may publish rules that read sensitive fields; empty: nobody
authIssuerPrefix: "https://your-host.org/keycloak/realms/"
networkPolicy:
  allowFrom:                                         # only these pods may call the service
    - podLabels: { app: kong }                       # the gateway on DIGIT 3.0
      namespace: egov                                # leave out if it is the namespace of this service
    - podLabels: { app: public-service }             # Studio's public-service
      namespace: studio
```

```
helm dependency update deploy/helm/eligibility-service
helm upgrade --install eligibility-service deploy/helm/eligibility-service -n egov -f my-values.yaml
```

Without `networkPolicy.allowFrom` the install stops and says so. If your cluster's network does not apply NetworkPolicies,
the policy is accepted but does nothing: ask your cluster's owner. If the pod can't reach the login server's public address,
set `authJwksUrl` to an address inside the cluster, with `{realm}` in it.

**3. Open the route in Kong.** Send `/eligibility` to `http://eligibility-service.egov:8080`, and keep the path as it is.

| Address | Login |
|---|---|
| `/eligibility/ui/*` and `GET /eligibility/v1/info` | none: a browser loads them before it has a token, and they hold no data about anyone |
| everything else under `/eligibility/v1` | a valid DIGIT token (publishing rules is checked again by the service: login, account, role) |
| `/eligibility/demo/*` and `/eligibility/actuator/*` | keep closed |

**4. Put the rules into MDMS.** Needs Python 3.9 or newer. Run it for each account:

```
MDMS_URL=https://your-host.org TENANT_ID=YOUR_ACCOUNT TOKEN=your-token python deploy/mdms/load.py src/main/resources/rulesets/CASHEW.json
```

In PowerShell, set each value first, for example `$env:MDMS_URL="https://your-host.org"`, then run the part from `python`.

**5. Check it.** This asks about a cashew trader whose scales are not calibrated (on Windows, run it in Git Bash):

```
curl -X POST https://your-host.org/eligibility/v1/_check -H "Authorization: Bearer your-token" -H "X-Tenant-ID: YOUR_ACCOUNT" -H "Content-Type: application/json" -d '{"serviceCode":"CASHEW","answers":{"raisedDryStorage":"YES","calibratedScales":"NO","traceabilityRecordsKept":"YES"}}'
```

The answer has `"outcome":"NOT_ELIGIBLE"` and the reason.

## If something doesn't work

| You see | Check |
|---|---|
| `ELIGIBILITY_RULESET_NOT_FOUND` | the account in `X-Tenant-ID`, the service code, the version, and that step 4 was done for this account |
| `ELIGIBILITY_RULESET_INVALID` | the rules have a mistake, so they are not run. The message names the first one; the rule screen shows all |
| `ELIGIBILITY_RULES_UNAVAILABLE` (503, or "not checked" in Studio) | MDMS can't be reached or refused the call: `MDMS_SERVICE_HOST` and the log |
| `ELIGIBILITY_HEADER_MISSING` | send the header `X-Tenant-ID` |
| `ELIGIBILITY_PUBLISH_OFF` | the message names the missing setting: `PUBLISH_ROLES` or `AUTH_ISSUER_PREFIX` (step 2) |
| `ELIGIBILITY_LOGIN_REQUIRED` | the person must sign in again; or the token's issuer does not start with `authIssuerPrefix` |
| `ELIGIBILITY_NOT_ALLOWED` | the person's login has none of the `publishRoles` (role names must match exactly) |
| `ELIGIBILITY_TENANT_MISMATCH` | the screen sent another account in `X-Tenant-ID` than the person's login is for |
| `ELIGIBILITY_APPROVAL_NEEDED` | the rules read a sensitive field; someone with a `sensitiveApproverRoles` role must publish them |
| `ELIGIBILITY_LOGIN_UNAVAILABLE` | the pod can't read the login server's keys: `authIssuerPrefix`, `authJwksUrl` and the log |
| `ELIGIBILITY_PUBLISH_FAILED` | MDMS refused the write or did not answer; the message says whether anything may have been saved |
| `ELIGIBILITY_PUBLISH_CONFLICT` | two people published the same rules at once; open them again and publish |
| The install stops: `networkPolicy.allowFrom is empty` | name the calling pods (step 2) |
| "The record could not be checked right now" | the Registry or LnP didn't answer in time, the register's name in the rule is wrong, or the caller's token may not read it |
| A screen in a frame says "Waiting for the application" or stays empty | the product's exact web address in `UI_ALLOWED_HOST_ORIGINS` (`https://host`, no path), and that it sends `ELIGIBILITY_CONTEXT` |
| The pod doesn't start | the config map `egov-service-host` and its two keys; the log names a wrong `UI_ALLOWED_HOST_ORIGINS` entry or `PUBLISH_LOGIN=none` with MDMS |
| `data.settingsNotes` in an answer | a setting of the workflow step is misspelt; the note says which, and what was used |

## What happens to one application?

Example: **a person of 76 applies for an old-age benefit. A grandson in the household can work.**

1. The applicant submits the form in Studio.
2. Studio calls `POST /eligibility/v1/studio/_plugin` with the application and the rule set's code and version.
3. The service reads that rule set from MDMS.
4. It keeps only the answers the rules use: here the date of birth, the household list and the household number. The rest is dropped.
5. It checks each rule:

| Rule | Kind | How | Result |
|---|---|---|---|
| 60 or over | `ANSWER` | works out the age from the date of birth | met |
| Nobody else in the household can work | `ANSWER` | looks at every person in the list | **not met** |
| Household is verified as poor | `RECORD` | asks the register: is there such a record? Yes or no | met |
| The community identified the household | `PERSON` | no system knows this | an officer checks |

6. It answers `NOT_ELIGIBLE`, flagged for the officer, with the reasons. The application goes on.
7. Studio keeps the answer with the application. The officer sees it in the panel and decides.

The four possible outcomes:

| Outcome | Meaning |
|---|---|
| `ELIGIBLE` | every rule that applies is met |
| `NOT_ELIGIBLE` | at least one rule is not met |
| `NEEDS_CHECK` | nothing failed, but an officer must look at something |
| `NOT_CHECKED` | the rules could not be run (none set up, wrong version, a mistake in them, MDMS down). **Not the same as not eligible.** Only Studio's address gives this one |

## Connect it to DIGIT Studio

Not connected yet. This is what Studio would add:

**1. Trust the address.** Add `eligibility-service` to `plugin-trusted-hosts` of Studio's public-service in each environment, and
register the operation `ELIGIBILITY` with `http://eligibility-service.egov:8080/eligibility/v1/studio/_plugin`. Give the call a time
limit above the block's look-up budget: `recommendedTimeoutMs` in `GET /eligibility/v1/info` (5000 ms with the defaults).

**2. Add the step to the service's workflow events**, on any action:

```json
{ "id": "evt_ELIGIBILITY_ACTION_1",
  "trigger": { "type": "ON_ACTION", "action": "ACTION_1" },
  "post": [ { "order": 0, "operation": "ELIGIBILITY", "version": "1.1", "required": false,
              "config": { "ruleSetCode": "MY_SERVICE_ELIGIBILITY", "ruleSetVersion": 1, "mode": "FLAG", "locale": "en" } } ] }
```

The designer makes one choice, `mode`, and Studio writes both settings from it: `"mode": "FLAG"` with `"required": false`, or
`"mode": "STOP"` with `"required": true`. `stepModes` in `GET /eligibility/v1/info` lists them. A stop answered to a step that is not
required is only logged by public-service and stops nothing.

| Setting in `config` | Default | Meaning |
|---|---|---|
| `ruleSetCode` | the rules of the service | which rules |
| `ruleSetVersion` | the newest | use exactly this version. Set it, so a published service never changes by surprise |
| `mode` | `FLAG` | `FLAG`: go on and flag for the officer. `STOP`: stop the action when the applicant is not eligible |
| `onNeedsCheck` | `CONTINUE` | stop mode only. `BLOCK`: also stop when an officer has to look at something |
| `onNotChecked` | `CONTINUE` | stop mode only. `BLOCK`: also stop when the rules could not be run (none set up, a wrong setting, MDMS down). By default a fault never stops an applicant |
| `blockAs` | `HTTP_ERROR` | how a stop is answered: HTTP 422, or with `STATUS` HTTP 200 and `"status": "FAILURE"`. public-service reads only the HTTP status today, so leave the default |
| `onNotEligible` | `FLAG` | the older form of `mode` (`BLOCK` = `STOP`), read only when `mode` is not given |
| `locale` | `en` | language of the reasons |

A stop is answered with a plain `message` first (the reasons, no codes or addresses). public-service runs the step before it
creates the application, so a stopped submit leaves no application and no record: use stop mode with care, ideally at a later
action.

**3. Keep the answer's `data` with the application**, one record for every time the step runs. The block never reads earlier
records, so they need not be sent back to it.

**4. Show the two screens** (see "Show the screens").

**5. When a service is published again**, call `POST /eligibility/v1/rulesets/_validate` with the form and `"formMustMatch": true`. It
finds rules that read a field the form no longer has.

Studio removes applicant details before the call. If a rule needs one, such as the date of birth, send it in `inputs`.
`GET /eligibility/v1/rulesets/{code}/_fields` lists what the rules read and marks the personal ones.

## Connect it to LnP

Not connected yet. LnP would:

1. after an application is submitted, call `POST /eligibility/v1/_check` with the licence type as `serviceCode`, the form answers as
   `answers`, and the user's own token;
2. keep the answer with the application. A licence type without rules answers 404: go on as today;
3. show the officer's panel in the employee app.

A rule can also ask LnP about a licence it issued ("the institution holds a valid licence"). That look-up is built: see `lnp:` in
[ADD-A-RULE.md](ADD-A-RULE.md).

## Show the screens

For frontend developers.

| Screen | For | Address |
|---|---|---|
| Rules | the person who sets up the service | `/eligibility/ui/rules.html`, full screen |
| Result | the officer | `/eligibility/ui/result.html`, a panel on the application page |

Nothing to install: put the page in a frame, wait until it says it is ready, then send it the details.

```html
<script>
  const origin = 'https://your-host.org';
  window.addEventListener('message', e => {
    const frame = document.getElementById('eligibility');
    if (e.origin !== origin || e.source !== frame.contentWindow) return;
    if (e.data.type === 'ELIGIBILITY_READY') frame.contentWindow.postMessage({ type: 'ELIGIBILITY_CONTEXT', data: {
      tenantId: 'YOUR_ACCOUNT', locale: 'en', token: userToken, serviceCode: 'MY_SERVICE',
      result: storedData, application: { serviceDetails: formAnswers } } }, origin);
    if (e.data.type === 'ELIGIBILITY_HEIGHT') frame.style.height = e.data.data.height + 'px';
  });
</script>
<iframe id="eligibility" src="https://your-host.org/eligibility/ui/result.html" title="Eligibility"></iframe>
```

| You send | For | Meaning |
|---|---|---|
| `tenantId`, `locale` | both | account and language (`en`, `pt`) |
| `token` | both | the signed-in user's DIGIT token, without "Bearer". Used only for calls to this service |
| `serviceCode`, `ruleSetCode`, `ruleSetVersion` | both | which rules |
| `formFields` | rules | the form's field names, for example `["dateOfBirth", "members.age"]` |
| `result` | result | the stored `data`, or `null` if there is none: the panel then says "Not checked" |
| `application` | result | `{ serviceDetails, address }`, for the "Check now" button |

| The screen sends | Meaning |
|---|---|
| `ELIGIBILITY_READY` | send the details now |
| `ELIGIBILITY_HEIGHT` `{ height }` | make the frame this high |
| `ELIGIBILITY_RULES_PUBLISHED` `{ ruleSetCode, version }` | keep this version in the service's set-up |
| `ELIGIBILITY_OFFICER_NOTE` `{ text }` | add this text to the officer's comments |

A working example is [demo/index.html](src/main/resources/static/demo/index.html). If your product runs on another web address than this
service, add that address to `UI_ALLOWED_HOST_ORIGINS`. Messages from any other address are ignored.

## The APIs

All start with `/eligibility`. Fields, examples and errors are in [docs/eligibility-service.yaml](docs/eligibility-service.yaml).

| API | What it does |
|---|---|
| `POST /v1/studio/_plugin` | the check, for a Studio workflow step |
| `POST /v1/_check` | the check, for any other product |
| `GET /v1/rulesets` | the account's rules; `?serviceCode=` for one service |
| `GET /v1/rulesets/{code}` | one rule set; `?version=` for an older one |
| `GET /v1/rulesets/{code}/_fields` | the answers the rules read |
| `POST /v1/rulesets/_validate` | finds mistakes in rules; saves nothing |
| `POST /v1/rulesets/_try` | runs draft rules on sample answers; saves nothing |
| `POST /v1/rulesets/_publish` | saves rules as a new version, in MDMS or a folder; needs a login with a publishing role |
| `GET /v1/info` | version, screens, step modes, time limits, whether publishing is on |
| `GET /actuator/health/liveness`, `GET /actuator/health/readiness` | health checks |

## Who can see what?

- **The Kong gateway checks the token for every address.** Inside the cluster, the NetworkPolicy lets in only the pods named at
  install. Never open the service to the internet without the gateway.
- **Publishing rules, the one write, is also checked by the service itself:** the login's signature against the realm's keys, the
  account (the token's realm, never only a header) and one of the publishing roles. Who published is saved with the version and
  written to the log.
- **The screens can be framed only by the addresses in `UI_ALLOWED_HOST_ORIGINS`** (the `frame-ancestors` header), and they take
  messages only from those addresses.
- **Look-ups use the caller's own token.** The Registry and LnP decide what that person may see. If they refuse, an officer checks.
- MDMS is read inside the cluster with the headers `X-Tenant-ID`, `X-Client-ID` and `X-User-ID`, without a token. A publish
  writes to MDMS with the publisher's id in `X-User-ID` and their own token.

## What data does it use?

| Data | What happens to it |
|---|---|
| Form answers the rules read | used for the check, then forgotten |
| Other answers sent by Studio | dropped before any rule runs |
| Name, phone, email | never used. A rule that reads one is refused |
| Identity numbers, home address or location, health facts | only if the rules list the field in `sensitiveFields` with the reason, and someone with an approver role publishes them |
| The id of the person who publishes rules | saved with that rule version and in the log (who published, with which role, when). Never their name, phone or email |
| The user's token and id | passed on to the Registry and LnP, never kept |
| The answer it gives | which rules are met and why. No values from the form |
| The log | rule codes, account, register and field names, errors. Not the request, not tokens |

Nothing goes outside DIGIT. No AI is used. The product that calls the service keeps the result.

## Settings

Nothing here sets an age, an amount or a deadline: those come only from the rules. The chart sets what a cluster needs.

| Setting | Default | In the chart | Meaning |
|---|---|---|---|
| `ELIGIBILITY_STORE` | `file` | `mdms` | where the rules are: files (local) or MDMS |
| `MDMS_SERVICE_HOST` | `http://mdms-v2.egov:8080` | from `egov-service-host` | MDMS address |
| `MDMS_CLIENT_ID`, `MDMS_USER_ID` | `eligibility-service` | | the headers MDMS asks for |
| `MDMS_TIMEOUT` | `5s` | | longest wait to connect to MDMS, and again for its answer |
| `REGISTRY_MODE` | `standin` | `digit` | `standin`: made-up records. `digit`: the real Registry and LnP |
| `REGISTRY_SERVICE_HOST` | `http://registry.egov:8080` | from `egov-service-host` | Registry address |
| `LNP_SERVICE_HOST` | `http://license-certificate.egov:8080` | same | LnP's certificate service |
| `REGISTRY_TIMEOUT` | `3s` | | longest wait to connect for one look-up, and again for its answer |
| `LOOKUP_BUDGET` | `2500ms` | | longest wait for all look-ups of one check together. After it, an officer checks the rest |
| `UI_ALLOWED_HOST_ORIGINS` | empty | `uiAllowedHostOrigins` | web addresses that may show the screens, separated by commas. Empty: only this service's own |
| `ELIGIBILITY_PUBLISH_DIR` | empty | | folder for rules published from the screen, only with `file`. Empty: publishing is off |
| `PUBLISH_ROLES` | empty | `publishRoles` | roles that may publish rules, comma-separated, exactly as in the login. Empty: nobody can publish |
| `SENSITIVE_APPROVER_ROLES` | empty | `sensitiveApproverRoles` | roles that may also publish rules reading a sensitive field. Empty: such rules can't be published from the screen |
| `AUTH_ISSUER_PREFIX` | empty | `authIssuerPrefix` | the token issuer without the realm. Empty: publishing is off |
| `AUTH_JWKS_URL` | issuer + `/protocol/openid-connect/certs` | `authJwksUrl` | where the pod reads a realm's signing keys, with `{realm}` in it |
| `PUBLISH_LOGIN` | `token` | | `none`: no login to publish, only for the file store on one computer (`docker compose` sets it). Refused with MDMS |
| `FIELDS_DENIED`, `FIELDS_SENSITIVE` | empty | | field names this install adds to the never-read list and to the needs-approval list, comma-separated |
| `networkPolicy.allowFrom` | none | required | the pods that may call the service (chart only) |
| `REGISTRY_STANDIN_FILE` | built in | | file with the made-up records |
| `SERVER_PORT`, `CONTEXT_PATH` | `8080`, `/eligibility` | same | port and first part of every address |
| `JAVA_OPTS` | 75% of the memory | `-Xmx256m -Xms128m` | Java memory |

## What is in the code?

Java 25, Spring Boot 4.1.1, under `src/main/java/org/egov/eligibility`:

| Folder | What it does |
|---|---|
| `controller` | the APIs |
| `engine` | decides each rule, finds mistakes in rules, keeps the field policy (`FieldPolicy.java`) |
| `client` | asks the Registry and LnP |
| `repository` | reads rules from MDMS or files |
| `dto` | the shape of rules, requests and answers |
| `exception` | errors in DIGIT's shape |
| `config` | settings, the login check for publishing (`PublishAccess.java`), the frame header (`FrameOrigins.java`) |

**Why is it built this way?**

| Choice | Why |
|---|---|
| Rules in MDMS, not in code | a rule changes without a release |
| A published version never changes | an old result can always be explained |
| The Registry and LnP are only asked yes or no | no copy of anyone's record |
| No database | the product that has the application keeps the result |
| The service checks the publishing login itself | it is the one write: a gap in the gateway must not let anyone change the rules |
| Fields needing approval are listed in the rules, with reasons | a reviewer sees at once what personal facts a service reads, and why |

**Change the code:**

| To add | Change |
|---|---|
| a comparison, such as "starts with" | `OPERATORS` and `leaf` in `ConditionEvaluator.java`; `OPS` in `ui/rules.html` and its words in `ui/block.js`; the lists in `deploy/mdms/Eligibility.RuleSet.schema.json` and the Swagger file |
| another place to look up facts | a class like `LnpLicenceLookup.java`, a line in `RoutingRecordLookup.java`, and its address in `config` |
| a language | `Messages.java` (has `en`, `pt`, `fr`) and, for the screens, `ui/block.js`, `ui/rules.html` and `ui/result.html` (have `en`, `pt`) |

## Run the tests

| Test | Command | Needs |
|---|---|---|
| Rules, APIs, look-ups | `./mvnw test` (Windows: `mvnw.cmd test`) | Java 25 |
| Both screens, in a real browser | `python tests/screens_test.py` | Java 25, `./mvnw package` first, Playwright |
| Accessibility and phone width | `python tests/accessibility_test.py` | the service running on port 8080, Playwright |
| Install, restart, upgrade, roll back | `python tests/kubernetes_test.py` | Docker, kind, kubectl, Helm |

Playwright: `pip install playwright`, then `playwright install chromium`. The tests use only your own computer.

Without Docker: `./mvnw package`, then `java -jar target/eligibility-service-0.2.4.jar`. To publish from the rule screen on your own
computer, add `PUBLISH_LOGIN=none` and `ELIGIBILITY_PUBLISH_DIR=published` to the environment.

## Limits

- Not connected to Studio or LnP yet, and this version has not been run with a real MDMS, Registry, LnP, Kong or login server.
  Publishing to MDMS and the login check are tested against stand-ins only (a fake MDMS, a local key server); the MDMS write uses
  the same call as `load.py`.
- The field policy goes by field names. A field with a name that says nothing (`q17`) is not recognised; add it to
  `FIELDS_SENSITIVE`. One person who holds both roles can write and approve.
- Logins are read as on DIGIT 3.0 (Keycloak): the account is the realm, roles are realm roles. Client roles are not read.
- "Today" in a rule is the date in UTC, so near midnight it can differ from the local date.
- Rules published to a folder are seen by that one pod only, so use MDMS on a cluster.
- The NetworkPolicy works only if the cluster's network applies policies (tested on a local kind cluster).
- Reading the rules from MDMS is not part of `LOOKUP_BUDGET`; `MDMS_TIMEOUT` limits it.
- Each check reads the account's rule sets from MDMS page by page, not one record by its id. With one record per version
  this stays small, but a very large number of versions means more reads.
- The example rules show how it works. Check them with the office that owns the law before real use.
