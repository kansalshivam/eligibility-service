# Changes

## 0.2.0 (1-2 Dec 2026, local only, not released)

Change of 3 Dec (later), after the Studio team confirmed public-service passes the step's settings as saved, unchecked:
- **The block checks its own settings.** A pinned `ruleSetVersion` that is not a whole number gives `NOT_CHECKED` with the
  reason (never "the newest rules"); `"1"`, `1` and `"1.0"` are the same version. A misspelt `onNotEligible`,
  `onNeedsCheck` or `blockAs` falls back to the safe choice and is named in `data.settingsNotes`. Tests: 84.

Change of 3 Dec, after the Studio team said a plug-in call can hold an applicant for up to 60 s (one shared client,
no per-operation timeout yet):
- **Time budget for look-ups.** All register and licence look-ups of one check together may take at most
  `LOOKUP_BUDGET` (default 2.5 s, a technical value). Past it, look-ups still running are abandoned and the rest are not
  made; those rules answer "an officer checks". A hanging register now gives a flagged answer in under 2 s (tests
  `LookupBudgetTest`, `PluginSlowRegisterTest`). Tests: 83; browser 20/20; accessibility 10/10; Kubernetes 42/42.
- Image rebuilt fresh: a new OpenSSL finding (3 high, 3.5.9-r2) fixed by 3.5.10-r0; scan 0 critical, 0 high.

Changes of 2 Dec, after the Studio team's review of the design against public-service and the Studio app:
- **Only declared answers are used.** The plug-in copies, path by path, only the fields the rule set declares
  (`/_fields`) from what the host sends; everything else is dropped before any rule runs.
- **Caller's access from `requestInfo`.** Studio sends the user's token in `requestInfo.authToken`, not as a header; the
  block now reads it there (only for register and licence look-ups), with the user's id; the user's name, mobile and
  email are never read or logged (end-to-end test `PluginCallerAccessTest`). Before this,
  look-ups from Studio would have had no access and answered "an officer checks".
- **Flag mode never answers with an error.** No rule set found (or a pinned version that does not exist) gives HTTP 200
  with outcome `NOT_CHECKED` and the reason, so the officer sees "not checked"; only stop mode answers 422.
- **One complete record per run:** the answer's `data` now carries `applicationNumber`, `checkedAt`, `ruleSet` and
  `blockVersion` next to action, outcome, flag and reasons.
- **"Not checked" in the officer panel**, distinct from "not eligible", with "check now" (guidance).
- **Republish check:** `/rulesets/_validate` with `formMustMatch: true` makes a rule that reads a renamed or removed
  form field an error.
- Stand-in host: generated action codes (`ACTION_1`) like Studio, and a "block not reachable" test switch.
- Tests: 79 unit/API; browser 19/19; accessibility 10/10.

Follows the product decisions of 30 Nov: Studio first; check after submit on submitted data; flag for the officer,
nothing refused; name, phone and email never used.

- **Flag is the default.** A not-eligible result lets the action go on and marks it for the officer
  (`onNotEligible: FLAG`); stopping the action is a setting (`BLOCK`). **Changed behaviour:** a host that relied on the
  0.1.0 default (stop) must now set `onNotEligible: BLOCK`.
- **Name, phone and email are never used.** A rule set that reads one is refused at validation and publish; the
  plug-in and the check drop such answers at any depth; `application.applicants` is never read.
- **Pinned versions.** The plug-in takes `ruleSetVersion`; the answer carries the rule set code and version and the
  action it ran at (`data.action`).
- **The block's own screens.** `ui/rules.html` (service designer: plain-language rules, try, checks, publish) and
  `ui/result.html` (officer: not met, to check, met; summary to the host's comments). A host shows them in a frame;
  messages only from origins in `UI_ALLOWED_HOST_ORIGINS`.
- **Versioned publish.** `POST /v1/rulesets/_publish` adds a new version and never changes a published one (file store
  with `ELIGIBILITY_PUBLISH_DIR`; off when not set; MDMS publishing is a next step).
- **Block info.** `GET /v1/info`: block and contract version, screens, allowed frame origins, whether publishing is on.
- Demo: `demo/index.html` is now a stand-in host showing designer → applicant → officer; the old page is
  `demo/checker.html`, without the check-before-applying button.
- Chart: `uiAllowedHostOrigins` value.
- Image: base packages upgraded at build (`apk upgrade`); the 1 Dec scan found 3 high in OpenSSL 3.5.9-r1, now r2. Scan: 0 critical, 0 high.
- Tests: 74 (8 new); Kubernetes install test 42/42; browser test of the screens 16/16 (`deploy/test/run_ui_test.py`); response time measured (`deploy/test/measure_response_time.py`).
- Accessibility and phone-width check 10/10 (`deploy/test/run_a11y_check.py`); rule-set picker no longer runs off a phone screen.
- Release checklist: `docs/Release checklist 0.2.0.md`; library list: `docs/Libraries in the image.md`.

## 0.1.0 (28-30 Nov 2026, local only)
First build: rules engine (answer, register and officer rules; three outcomes), validator, registry and issued-licence
look-ups with the caller's access, MDMS v2 store, Studio plug-in endpoint, fields list, 29 Mozambique rule sets and a
benefit example, demo page, Helm chart. 66 tests, Kubernetes 27/27, image scan 0 critical, 0 high.
