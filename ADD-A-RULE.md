# Add or change a rule

For whoever sets up a service. No coding. Each service has one **rule set**: a small JSON file with its rules.

The easiest way is the rule screen. Start the service (`docker compose up --build`) and open
http://localhost:8080/eligibility/ui/rules.html. It shows each rule in plain words, finds mistakes and lets you try sample answers.

## The example

A benefit is for people who are **18 or older**. The form asks for the date of birth in the field `dateOfBirth`.

**Step 1. Write the file** `my-rules.json`:

```json
{
  "code": "MY_SERVICE_ELIGIBILITY",
  "version": 1,
  "name": { "text": { "en": "My benefit" } },
  "appliesTo": { "product": "STUDIO", "serviceCode": "MY_SERVICE" },
  "rules": [
    {
      "id": "R1_ADULT",
      "kind": "ANSWER",
      "label": { "text": { "en": "The applicant is 18 or older." } },
      "source": { "text": { "en": "Benefit law, article 4" } },
      "check": { "field": "dateOfBirth", "fn": "ageYears", "op": "greaterThanOrEqual", "value": 18 },
      "failReason": { "text": { "en": "The applicant is under 18." } },
      "nextStep": { "text": { "en": "A parent or guardian can apply instead." } }
    }
  ],
  "questions": { "dateOfBirth": { "label": { "text": { "en": "Date of birth" } }, "type": "date", "personal": true } }
}
```

**Step 2. Try it.** On the rule screen, open "The rules as JSON (advanced)", paste the file and press "Use this JSON". "Checks" shows any
mistakes. Under "Try the rules", give a date of birth and press "Try".

**Step 3. Load it** into MDMS:

```
MDMS_URL=https://your-host.org TENANT_ID=YOUR_ACCOUNT TOKEN=your-token python deploy/mdms/load.py my-rules.json
```

**Step 4. Point the service to it:** put `ruleSetCode` and `ruleSetVersion` in the workflow step
([how](README.md#connect-it-to-digit-studio)).

**To change a rule later:** edit the file, raise `version` to 2, load it again, and point the service to version 2. Version 1 stays as it
was, so old results can still be explained.

## What is in a rule?

| Part | What to write |
|---|---|
| `id` | a short name, different for every rule |
| `kind` | who can decide it, see below |
| `label` | the condition in one plain sentence. Applicants and officers read it |
| `source` | the law or notice it comes from. Every number and date comes from there, never from a guess |
| `when` | optional: only check the rule in this case |
| `check` or `record` | the condition |
| `failReason` | what is not met |
| `nextStep` | what the applicant can do |
| `onFail` | optional: `NEEDS_CHECK` sends a failed rule to the officer instead of counting as "not met" |

Write one condition per rule, so every result has one clear reason. Texts can have several languages:
`{ "text": { "en": "...", "pt": "..." } }`.

`questions` says how the form asks for each answer. The screens use it, and `"personal": true` marks answers about the person.

`tenantId` is optional: with an account's id, the rules are only for that account.

## Which kind?

| The condition… | Kind |
|---|---|
| can be decided from the form | `ANSWER` |
| depends on a record another office keeps | `RECORD` |
| needs a person to look | `PERSON` |

Not sure? Use `PERSON`. An officer then checks it.

## ANSWER: check the form

`{ "field": "area", "op": "lessThan", "value": 50 }`

| `op` | Meaning |
|---|---|
| `equals`, `notEquals` | is, is not |
| `greaterThan`, `greaterThanOrEqual` | more than, at least |
| `lessThan`, `lessThanOrEqual` | less than, at most |
| `between` | from and to, both included: `"value": [1, 5]` |
| `in`, `notIn` | is one of, is not one of: `"value": ["SHOP", "MARKET"]`. With several choices ticked: all of them are, none of them is |
| `contains` | a list or text includes the value |
| `isEmpty`, `isNotEmpty` | not given, given |
| `isTrue`, `isFalse` | yes, no |

A `value` can also be another answer (`"$.otherField"`) or today (`"$today"`). Dates are written `2026-12-31`. A field inside another one
is written with a dot: `address.district`.

**Join conditions** with `all` (every one) or `any` (at least one), or turn one around with `not`:

```json
{ "any": [ { "field": "ownsLand", "op": "isTrue" }, { "field": "rentsLand", "op": "isTrue" } ] }
```

**Work something out first** with `fn`:

| `fn` | Gives |
|---|---|
| `ageYears` | whole years since a date |
| `daysSince`, `daysUntil` | days from a date, days to a date |
| `count` | how many items a list has; with `where`, how many that match |
| `sum` | the total of one number in a list; `of` names the number |

The first three count to today, or to another date with `"asOf": "$.otherDate"`.

**Look at every item of a list** with `everyItem` (all of them) or `anyItem` (at least one). "Nobody in the household can work":

```json
{ "everyItem": { "list": "householdMembers", "where": { "field": "ableToWork", "op": "isFalse" } } }
```

## RECORD: ask a register

"Commercial transporters hold a valid registration on the day of the movement":

```json
"when": { "field": "transporterType", "op": "equals", "value": "COMMERCIAL_TRANSPORTER" },
"record": { "schema": "transporter-registration",
            "match": { "registrationNo": "$.transporterRegNo" },
            "activeOn": "$.movementDate",
            "require": "EXISTS" }
```

| Part | Meaning |
|---|---|
| `schema` | the register's code in the DIGIT Registry, or `lnp:` and a licence type (`lnp:HEI_LICENCE`) for a licence LnP issued |
| `match` | field in the register, and the form answer it must equal. For `lnp:` use `certificateNumber` |
| `activeOn` | the day the record must be valid: an answer or `$today` |
| `require` | `EXISTS`: met when there is such a record. `NOT_EXISTS`: met when there is none, for example "not on the restricted list" |

## What never happens

- A missing answer or a register that is down never passes or fails anyone. An officer checks it.
- A rule can't read the applicant's name, phone or email. Such a rule is refused.
- A rule that reads an identity number, a home address or location, or a health fact must say why, in `sensitiveFields`:

  ```json
  "sensitiveFields": [ { "field": "disabilityPercent", "reason": "The benefit is only for people with a disability." } ]
  ```

  Without it the rules are refused. With it, only someone with an approver role can publish them. `GET /eligibility/v1/info`
  lists the words that make a field sensitive (`fieldPolicy`). A field the policy does not recognise from its name, but that is
  personal, belongs in `FIELDS_SENSITIVE` of your install.
