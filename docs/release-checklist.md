# Release checklist

Go through this before every release, before the service is offered to accounts.

| # | Check | How |
|---|---|---|
| 1 | No critical or high security findings, no secrets in the image | `docker build --pull --no-cache -t eligibility-service:check .` then `trivy image --severity CRITICAL,HIGH eligibility-service:check` |
| 2 | List of everything inside the image | `trivy image --format cyclonedx --output libraries.json eligibility-service:check` |
| 3 | All tests pass | [README, Run the tests](../README.md#run-the-tests) |
| 4 | Data in and out is still as described | [README, What data does it use?](../README.md#what-data-does-it-use) |
| 5 | It calls only MDMS, the DIGIT Registry and LnP | the folders `client` and `repository` |
| 6 | If the plug-in's request or answer changed, `CONTRACT_VERSION` in `BlockInfoController.java` is raised | `GET /eligibility/v1/info` |
| 7 | Same version in `pom.xml`, `Chart.yaml` (both lines), the Swagger file and the README's commands | search for the old version |
| 8 | What changed is written down | [CHANGELOG.md](../CHANGELOG.md) |
| 9 | Who owns fixes and takes security reports | not decided yet |
