# LnP integration (proposed, for review; nothing merged)

How LnP's `certificate-service` would use the eligibility service. Written against branch `dev-test` (the build
running on test-lts). Three small changes, all off by default.

## 1. Call it at apply (Layer 3.6)
`CertificateService.apply(...)` already runs a chain of checks: envelope → parties exist (registry) → party details →
documents → form schema (Layer 3) → category (Layer 3.5) → validity (Layer 4) → boundary (Layer 5) → OTP (Layer 6).
Insert right after `categoryService.validateForApply(...)`:

```java
// Layer 3.6: eligibility. Off unless egov.eligibility.enabled=true; a licence type without a rule set is
// unaffected. NOT_ELIGIBLE stops the application with the reasons; NEEDS_CHECK continues and the open points go to
// the officer; the result is kept with the application (see 2).
Map<String, Object> eligibility = null;
if (eligibilityClient.enabled()) {
    eligibility = eligibilityClient.checkAtSubmit(certificateTypeCode, request.certificateDetail(),
            tenantId, userId, accessToken, locale);
    if (eligibility != null && "NOT_ELIGIBLE".equals(eligibility.get("outcome"))) {
        throw CertificateException.conflict("ELIGIBILITY_NOT_MET", reasonsOf(eligibility));
    }
}
```
`reasonsOf` joins each failed rule's `label: reason (nextStep)`. Same shape as the existing renewal check
(`RenewalStatus(eligible, reason, message)` → `CertificateException.conflict(reason, message)`).
Client: `EligibilityClient.java` in this folder.

## 2. Keep the result with the application
`certificate` has no free JSON column today. Proposed Flyway migration (for the LnP team):
```sql
ALTER TABLE certificate ADD COLUMN eligibility_result JSONB;
```
Stored once at apply, never recomputed, so an officer and an auditor always see what was decided, on which rule-set
version, and when (the same idea as LnP's frozen party snapshot).

## 3. Show it
- **Citizen app:** before the form, a "check if you can apply" step calls `POST /eligibility/v1/_check` with
  `mode: PRECHECK` (guidance only). On a refused submit, the reasons above are shown.
- **Employee app:** a small panel on the application: each rule with Met / Not met / To check, the reason, and the
  facts used. "To check" lines match the officer's checklist.

## Settings
| Key | Default | Meaning |
|---|---|---|
| `egov.eligibility.enabled` | `false` | Turn the check on for this deployment |
| `digit.services.eligibility.base-url` | `http://eligibility-service.egov:8080` | Service host |

## What does not change
Form schema, categories, workflow, fees, documents, renewal. Licence types without rule sets behave as today.
