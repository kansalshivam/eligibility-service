# How to write eligibility rules

For whoever sets up a service: an LnP account admin, a DIGIT Studio service designer, or a partner preparing a
template. No coding. One rule set per service.

## 1. Start from the law, one condition per rule
Take each eligibility condition from the law or notice for the service, and write it as one plain sentence: the
**label**. That sentence is what the applicant and the officer read. Note where it comes from: the **source**
(for example "Decree 12/2024, art. 5"). Every number, date or list in a rule comes from that source, never from
habit or a guess.

## 2. Pick the kind
| If the condition… | Kind | Example |
|---|---|---|
| can be decided from what the applicant answers on the form | **ANSWER** | "Scales used for buying are calibrated" (form asks: calibrated scales? YES/NO) |
| depends on a record another office keeps | **RECORD** | "The transporter holds a valid registration" (asks the registry); "The applicant holds a fertiliser operator licence" (asks LnP, schema `lnp:FERT_OPERATOR`) |
| needs a person to look or judge | **PERSON** | "The holder owns the animals or holds written authority" |
When in doubt, choose PERSON. It is never wrong: an officer checks it, exactly as today.

## 3. Say when it applies (optional)
Some conditions apply only in some cases. Add **when**: "only if the purpose is slaughter", "only if the
transporter is commercial". If the case doesn't apply, the rule shows "does not apply".

## 4. Write the check
Conditions use the same words as Studio's display logic:
`equals`, `notEquals`, `greaterThan`, `greaterThanOrEqual`, `lessThan`, `lessThanOrEqual`,
`between` (both ends included), `in`, `notIn`, `contains`, `isEmpty`, `isNotEmpty`, `isTrue`, `isFalse`.
Join several with **all** (every one must hold) or **any** (at least one). Keep it shallow: if a rule needs more
than a couple of levels, split it into two rules, so every result has a clear cause.
Use `greaterThanOrEqual` or `lessThan` on purpose: "18 or older" is `greaterThanOrEqual 18`; "under 18" is
`lessThan 18`. `between [1, 5]` includes 1 and 5.

### Calculated values
Write the law's words, not a stored age or count. A check can work the value out first with **fn**:
- `ageYears`: whole years from a date (date of birth) to today, or to another date in the answers (`asOf`).
  "60 or over" is `{"field":"dateOfBirth","fn":"ageYears","op":"greaterThanOrEqual","value":60}`. A person is 60 on
  their 60th birthday.
- `daysSince` / `daysUntil`: days from or to a date ("inspected within the last 30 days", "at least 7 days' notice").
- `count`: how many items a list has, or only those matching `where` ("at least one child under 5").
- `sum`: adds up one number (`of`) across a list ("household income in total").
If the date is missing, or one item has no number, the rule becomes "to check", never "not met".

### Conditions on every item of a list
For lists in the form (household members, animals, products): **anyItem** (at least one item matches) or
**everyItem** (all items match). Inside `where`, use the item's own fields.
"No other member is able to work" is `{"everyItem":{"list":"householdMembers","where":{"field":"ableToWork","op":"isFalse"}}}`.
An empty list: `everyItem` holds, `anyItem` does not. A missing list, or an item with that answer missing, is "to
check".

## 5. Tell the applicant what went wrong and what to do
For ANSWER and RECORD rules, write:
- **failReason**: what is not met, in plain words ("The transporter registration was not found as valid on the
  movement date.");
- **nextStep**: what they can do ("Check the registration number, or use a registered transporter.").
Write both in every language the service runs in.

## 6. Check before publishing
The rule editor (in the demo) checks a draft as you type and can try it on sample answers; a draft only ever gives
guidance, never a decision.

Send the rule set with the service's form to `POST /eligibility/v1/rulesets/_validate`. It reports:
- **errors** (cannot publish): unknown operator, a rule missing what its kind needs, duplicate ids;
- **warnings** (look again): a field the form doesn't have, no reason or next step, no source, nesting too deep.

## 7. What the applicant and officer see
- **Before applying** (guidance only): "You meet these conditions / these are not met, because… / an officer will
  check these."
- **At submit**: a "not met" condition stops the application with the reason (or sends it to an officer, if the
  service is set that way); "to check" conditions go to the officer.
- **The officer** sees every rule: met, not met, to check, does not apply, with the reason and which answers and
  records were used.

## 8. What never happens
- A missing answer or a registry that cannot be reached never refuses or passes anyone; that rule becomes "to check".
- The service never stores answers or personal details, and never shows a record's contents, only yes or no.

## Example (animal movement, one rule)
```json
{
  "id": "R4_TRANSPORTER_REGISTERED",
  "kind": "RECORD",
  "label": { "text": { "en": "Commercial transporters hold a valid transporter registration.",
                       "pt": "Os transportadores comerciais possuem registo de transportador válido." } },
  "source": { "text": { "en": "Licence type eligibility line 4" } },
  "when": { "field": "transporterType", "op": "equals", "value": "COMMERCIAL_TRANSPORTER" },
  "record": { "schema": "transporter-registration", "match": { "registrationNo": "$.transporterRegNo" },
              "activeOn": "$.movementDate", "require": "EXISTS" },
  "failReason": { "text": { "en": "The transporter registration was not found as valid on the movement date." } },
  "nextStep": { "text": { "en": "Check the registration number, or use a registered transporter." } }
}
```
