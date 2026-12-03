# Release checklist: eligibility-service 0.2.0

The checklist a block's contributor sends with every release, before the block is offered to accounts (point 8 of
the plug-in design). Status: **local build, not released, not pushed, not deployed.** Image, scan, library list and install test are from the final local build of 3 Dec. Every line points at evidence
in this folder.

| # | Item | Answer for 0.2.0 | Evidence |
|---|---|---|---|
| 1 | Image scan: no critical or high findings, no secrets | 0 critical, 0 high, no secrets (rescanned on the final build 3 Dec; the first scan on 1 Dec found 3 high in the base image's OpenSSL, fixed by upgrading base packages at build) | `deploy/test/trivy-report.txt`, `Dockerfile` |
| 2 | What is inside the image | 55 Java libraries, 44 system packages, Java 25 runtime | `docs/Libraries in the image.md` (`tools/library_list.py`) |
| 3 | Data in and out, field by field, personal ones marked | In: only the form answers each rule set declares (everything else the host sends is dropped first), personal ones marked; never name, phone or email; the caller's token only for look-ups, user details never read. Out: outcome, reasons, rule set code and version, flag | `GET /eligibility/v1/rulesets/{code}/_fields`; `engine/ContactFields.java`; `docs/openapi.yaml` |
| 4 | What it stores, and for how long | Nothing about anyone. Rule sets only: in MDMS (installed) or files; published versions are kept and never changed | `docs/Design, safety and tests.md` §6; `store/` |
| 5 | Every address it calls, and whether an outside service sees the data | MDMS v2 (rule sets), DIGIT Registry (yes/no look-ups), LnP certificate search (issued licences). No service outside DIGIT. No AI model | `deploy/helm/eligibility-service/values.yaml`; `facts/` |
| 6 | Access it needs | None of its own. Look-ups use the caller's own token; matching records are read only to decide yes or no, never kept or returned | `facts/DigitRegistryLookup.java`, `facts/LnpLicenceLookup.java` |
| 7 | Contract version and contract tests | Plug-in contract 1.0 (`GET /v1/info`); 84 automated tests incl. the plug-in contract, a hanging register and bad step settings | `mvnw test`; `api/BlockInfoController.java` |
| 8 | Install test: install, scale, failure, upgrade, rollback | 42 of 42 checks on a local Kubernetes cluster with the chart (rerun on the patched image) | `deploy/test/run_k8s_test.py`, `deploy/test/k8s_results.json` |
| 9 | The block's own screens tested | 20 of 20 browser checks: designer publishes a new version, applicant flagged / stopped (422), block not reachable shows 'not checked', officer panel, summary to comments, Portuguese, generated action codes, and a host on another origin is ignored unless allowed | `deploy/test/run_ui_test.py`, `deploy/test/ui_results.json`; accessibility and phone width 10/10: `deploy/test/run_a11y_check.py`, `a11y_results.json` |
| 10 | Speed | Plug-in answer on one machine, stand-in registry: median 5-14 ms, 95th percentile under 28 ms; 8 callers at once 1,644 calls a second, 0 errors. A real registry adds its own time; all look-ups of one check together stop at 2.5 s (`LOOKUP_BUDGET`), and what is left answers "an officer checks" | `deploy/test/measure_response_time.py`, `deploy/test/response_times.json` |
| 11 | Change notes | Behaviour change: flag is now the default | `CHANGES.md` |
| 12 | Who owns fixes and how a security issue is reported | Open: decided with the Studio team when the block gets its repository | - |
