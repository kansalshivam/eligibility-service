# DIGIT Studio integration (proposed, for review)

Status: works against a stand-in host on my machine (`/eligibility/demo/index.html`). Nothing here has run inside
Studio. Updated 2 Dec after the Studio team's review of the code (public-service and the Studio app): facts marked
**REPORTED** come from that review of code I cannot read; facts marked **CHECKED** I read in Studio's served app or
public charts. Anything else is a proposal.

## The agreed first use
Check **after submit**, on the **data the applicant submitted**, and **flag** a failed check for the officer. Nothing
is refused. Name, phone and email are never used. "Stop the action" stays a setting for later.

## What Studio does today
- public-service runs `events` on workflow actions: `ON_ACTION` with an action code, ordered `post` operations,
  `required` true or false. Billing is the first operation on this path. **CHECKED** (served app writes them).
- Action codes are generated (`ACTION_1`, `ACTION_2`, ...; `FEE_…`, `PAY_…` for payment actions); the readable name is
  only a label. **CHECKED**.
- A required step stops on an HTTP error; a `status: FAILURE` body is not read. An optional step (`required: false`)
  that fails is only logged and skipped. Only `demandDetails` is kept from an answer today. **REPORTED**.
- The late-answer route is not generic: payment moves the workflow on through a payment-only listener, and the
  transition events are not run generically. **REPORTED**.
- public-service forwards the full `requestInfo` (the user's token and `userInfo`: name, mobile, email) and the whole
  application except `applicants`. **REPORTED**.
- The event `version` is stored, not checked. **REPORTED**.
- On publish, Studio rebuilds `events` and `plugins` from the payment set-up whenever the service has payments, so an
  event added by hand is lost then (kept when the service has no payment). **CHECKED** (served app).
- `PLUGIN_TRUSTED_HOSTS`: the public chart's default is `studio-calculator-service`
  (`charts/digit3/studio/public-service/values.yaml`); environment files do not set it; an empty value allows every
  host. **CHECKED** (chart) / **REPORTED** (empty = all).

## What the block does with what it receives
- Keeps **only the answers its rules declare** (`GET /eligibility/v1/rulesets/{code}/_fields`), copied path by path from
  `application.serviceDetails`, `application.address` and `inputs`; everything else is dropped before any rule runs.
  Name, phone and email are dropped even if declared, and a rule set that reads one is refused.
- Uses the caller's access **only** for register and issued-licence look-ups: the `Authorization` header, else
  `requestInfo.authToken`, plus the user's id (`userInfo.uuid`, sent to those look-ups as `X-User-ID`). It never reads
  the user's name, mobile or email, and logs none of it. With no access, those rules answer "an officer checks".
- **Confirmed by the Studio team (REPORTED, 3 Dec):** public-service passes the event's `config` to the block as saved
  (it only adds `billingSlabs`) and does not validate it. So the block checks its own settings: an unreadable pinned
  version answers NOT_CHECKED; other bad values fall back to the safe choice and are listed in `data.settingsNotes`. With
  no config at all: flag, the service's newest rule set, English.
- Logs: rule-set loads, publishes (code, version, tenant), look-up failures (register name and field names, never
  values), unexpected errors. Never request bodies, tokens or user details. Stores nothing about anyone.

## The answer (one record per run)
Flag mode (default): **always HTTP 200**, `status: SUCCESS`, with:
```json
{ "data": {
    "operation": "ELIGIBILITY", "applicationNumber": "APP-7", "action": "ACTION_1",
    "outcome": "NOT_ELIGIBLE", "flaggedForOfficer": true, "blockVersion": "0.2.0",
    "checkedAt": "2026-12-02T11:40:36Z", "ruleSet": { "code": "MY_SERVICE_ELIGIBILITY", "version": 2 },
    "reasons": ["…one plain line per unmet or open condition…"],
    "eligibility": { "…rule by rule, with sources…": "" } } }
```
`outcome` is `ELIGIBLE`, `NOT_ELIGIBLE`, `NEEDS_CHECK` (an officer must look) or `NOT_CHECKED` (the step ran but no
rules were found; `data.error` says why). Stop mode (`onNotEligible: BLOCK`, with `required: true`): HTTP 422 with the
same `data`, a plain `message` and DIGIT `Errors`.

**Time.** All register and licence look-ups of one check together stop at `LOOKUP_BUDGET` (default 2.5 s); what is
left answers "an officer checks". So the block answers well inside a short per-operation `timeoutMs` on Studio's side
(proposed; today public-service uses one shared client: 10 s connect, 30 s to first response, 60 s overall, REPORTED).

If the block does not answer at all, an optional step leaves no record; the officer panel then shows **"Not checked
at this step"**, never "not eligible", and the officer may run a check now (marked as guidance).

## What Studio would add (labels as in the design v3)
1. **Register the operation**: an `ELIGIBILITY` operation and the block's address, and the address on the trusted
   list. *Small Studio change; which MDMS entries: question to the Studio team.*
2. **Designer state and publish** (follows the payments pattern): keep a `uiblocks` list (block, action code,
   flag/stop, rule set code and version) and generate the event at publish, merged with the payment events, so it
   survives republish. *Small Studio change.*
```json
{ "id": "evt_ELIGIBILITY_ACTION_1", "trigger": { "type": "ON_ACTION", "action": "ACTION_1" },
  "post": [ { "order": 0, "operation": "ELIGIBILITY", "version": "1.0", "required": false,
              "config": { "ruleSetCode": "MY_SERVICE_ELIGIBILITY", "ruleSetVersion": 2, "onNotEligible": "FLAG", "locale": "pt" } } ] }
```
3. **Keep the answer**: store the `data` of an ELIGIBILITY step with the application, one record per run (history on
   send back / resubmit). *Small Studio change; where: question.*
4. **Officer panel**: show the block's result screen in the application view, passing the stored record. *New work.*
5. **Republish check**: call `POST /eligibility/v1/rulesets/_validate` with the form schema and `formMustMatch: true`;
   a rule reading a renamed or removed field is then an error that stops the publish. *Small Studio change.*
6. **Designer UI**: a "Building blocks" section on the action panel; "Set up rules" opens the block's rule screen.
   *New work.*

## The block's own screens
| Screen | Path | Who | Shown as |
|---|---|---|---|
| Rules | `/eligibility/ui/rules.html` | service designer | full screen, opened from the service's set-up |
| Result | `/eligibility/ui/result.html` | officer | panel on the application view |

**How a host shows them.** Open the page in a frame. When the page sends `{type: "ELIGIBILITY_READY"}`, answer with
`{type: "ELIGIBILITY_CONTEXT", data: {...}}`:

| Field | For | Meaning |
|---|---|---|
| `tenantId`, `locale` | both | account and language |
| `serviceCode`, `ruleSetCode`, `ruleSetVersion` | both | which rules |
| `token` | both | only needed by the rule screen (to publish) and for "check now"; used only for calls to the block |
| `formFields` | rules | the service form's field codes (list items as `list.itemField`) |
| `result` | result | the stored record (`data`), shown as is; `null` when the step left no record |
| `application` | result | `{serviceDetails, address}`, used only for "check now" |

The screens send back `ELIGIBILITY_HEIGHT {height}`, `ELIGIBILITY_RULES_PUBLISHED {ruleSetCode, version}` and
`ELIGIBILITY_OFFICER_NOTE {text}`. Messages are accepted only from the parent window and only from origins listed in
`UI_ALLOWED_HOST_ORIGINS` (chart value `uiAllowedHostOrigins`); replies go only to that origin.

## Settings (in the event's `config`, all optional)
| Setting | Values | Default | Meaning |
|---|---|---|---|
| `onNotEligible` | `FLAG`, `BLOCK` | `FLAG` | Flag for the officer and go on, or stop the action (stop needs `required: true`) |
| `onNeedsCheck` | `CONTINUE`, `BLOCK` | `CONTINUE` | What open points do |
| `blockAs` | `HTTP_ERROR`, `STATUS` | `HTTP_ERROR` | How a stop is answered |
| `ruleSetCode`, `ruleSetVersion` | code, number | the service's newest rule set | A pinned version is used exactly; if it does not exist the answer is NOT_CHECKED, never another version |
| `locale` | `en`, `pt`, `fr`, ... | `en` | Language of the reasons |

## LnP and Studio: one block, two envelopes
Same engine, rules and result. Studio calls `/v1/studio/_plugin` with Studio's envelope and gets the plug-in answer
above. LnP (`integration/lnp`, parked) calls `/v1/_check` with the answers and gets the check result directly; that
pack still stops on "not eligible" (written before the flag decision) and switches to flag when LnP resumes.
