# Changelog

## 0.2.4
- Publishing: an `X-Tenant-ID` naming the login's account in another case (`studio` for the realm `STUDIO`) is the same
  account. Before, it was refused with `ELIGIBILITY_TENANT_MISMATCH`.
- The set-up examples name Studio's designer roles (`STUDIO_DESIGNER`, `STUDIO_ADMIN`); the chart's default stays empty.

## 0.2.3
- Publishing works with MDMS: each publish adds a new version, one above the highest MDMS returns; an older version is never
  changed. Two publishes at once: one is refused with `ELIGIBILITY_PUBLISH_CONFLICT`.
- Publishing checks the login itself: a signed DIGIT login, the account from the login (not only a header) and one of
  `PUBLISH_ROLES`. Off until roles and the login server are set. Who published, with which role, is saved with the version and logged.
- Field policy: identity numbers, home address and health facts are read only when the rules list them in `sensitiveFields` with
  a reason, and someone with a `SENSITIVE_APPROVER_ROLES` role publishes them. Each install can add fields to either list.
- Stop mode is one setting, `mode` (`FLAG` or `STOP`); the screens write `required` from it. The older `onNotEligible` still works.
- Behaviour change: in stop mode, a fault (rules not set up, a wrong setting, MDMS down) no longer stops the applicant. To stop
  anyway, set `onNotChecked: BLOCK`.
- A stop's answer starts with a plain `message` (the reasons, no codes or addresses).
- Settings that do nothing (`onNeedsCheck: BLOCK` in flag mode, a misspelt `mode`) are named in the answer.
- The screens send `frame-ancestors`: only the listed hosts can show them in a frame.
- The chart installs a NetworkPolicy: only the pods named in `networkPolicy.allowFrom` may call the service. The install stops if none are named.
- `GET /info`: contract 1.1, the look-up budget, a recommended time limit for the call, the two step modes, the field policy and
  how publishing logs in.
- A large `additionalDetails` in the plug-in call is ignored, never read.

## 0.2.2
- A record or licence whose end date can't be read goes to the officer. Before, it counted as still valid.
- An unexpected or cut-off answer from the Registry or LnP goes to the officer. Before, it counted as "no record".
- "Is not one of" on a multiple-choice answer fails when any chosen option is in the list.
- A multiple-choice answer compared with a single value goes to the officer.
- Rules with mistakes are never run (`ELIGIBILITY_RULESET_INVALID`), and mistakes deep inside a condition are found.
- Rule screen: editing a rule keeps the parts the form doesn't show.

## 0.2.1
- Flag mode answers `NOT_CHECKED` when the rules can't be read from MDMS. Before, it answered HTTP 500.
- A pinned `ruleSetVersion` also counts when only the service is given.
- All rule sets are read from MDMS, page by page.
- The answer in an officer rule's `when` now reaches the rule in a Studio call.
- A rule that reads a name, phone or email inside a list is refused.
- Errors for wrong addresses and parameters have DIGIT's `Errors` shape; a wrong `?version=` answers 400.
- "Check now" in the officer's panel runs as guidance (`PRECHECK`).
- Docker builds the jar itself.

## 0.2.0
- A failed check is a flag for the officer by default. To stop the action, set `onNotEligible` to `BLOCK`.
- Name, phone and email are never used. Only the answers the rules read are kept.
- Screens for rules and for the officer. Every publish makes a new version.
- A time limit for all look-ups of one check (`LOOKUP_BUDGET`).
- The settings of a workflow step are checked; a mistake is named in the answer.

## 0.1.0
- First version: rules, look-ups in the Registry and LnP, Studio's plug-in address, Helm chart.
