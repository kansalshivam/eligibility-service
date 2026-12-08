# Changelog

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
