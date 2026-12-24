# ccd-data-store-api 
[![API v1_internal](https://img.shields.io/badge/API%20Docs-v1_internal-e140ad.svg)](https://hmcts.github.io/cnp-api-docs/swagger.html?url=https://hmcts.github.io/cnp-api-docs/specs/ccd-data-store-api.v1_internal.json)
[![API v1_external](https://img.shields.io/badge/API%20Docs-v1_external-e140ad.svg)](https://hmcts.github.io/cnp-api-docs/swagger.html?url=https://hmcts.github.io/cnp-api-docs/specs/ccd-data-store-api.v1_external.json)
[![API v2_internal (beta)](https://img.shields.io/badge/API%20Docs-v2_internal%20%28beta%29-4286f4.svg)](https://hmcts.github.io/cnp-api-docs/swagger.html?url=https://hmcts.github.io/cnp-api-docs/specs/ccd-data-store-api.v2_internal.json)
[![API v2_external (beta)](https://img.shields.io/badge/API%20Docs-v2_external%20%28beta%29-4286f4.svg)](https://hmcts.github.io/cnp-api-docs/swagger.html?url=https://hmcts.github.io/cnp-api-docs/specs/ccd-data-store-api.v2_external.json)
[![Build Status](https://travis-ci.org/hmcts/ccd-data-store-api.svg?branch=master)](https://travis-ci.org/hmcts/ccd-data-store-api)
[![Docker Build Status](https://img.shields.io/docker/build/hmcts/ccd-data-store-api.svg)](https://hub.docker.com/r/hmcts/ccd-data-store-api)
[![codecov](https://codecov.io/gh/hmcts/ccd-data-store-api/branch/master/graph/badge.svg)](https://codecov.io/gh/hmcts/ccd-data-store-api)
[![Codacy Badge](https://api.codacy.com/project/badge/Grade/3038977127484764ad0ae9b81a1a14ad)](https://www.codacy.com/app/adr1ancho/ccd-data-store-api?utm_source=github.com&amp;utm_medium=referral&amp;utm_content=hmcts/ccd-data-store-api&amp;utm_campaign=Badge_Grade)
[![Known Vulnerabilities](https://snyk.io/test/github/hmcts/ccd-data-store-api/badge.svg)](https://snyk.io/test/github/hmcts/ccd-data-store-api)
[![HitCount](http://hits.dwyl.io/SP9gBJ/ccd-data-store-api.svg)](#ccd-data-store-api)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)

Store/search cases and provide workbaskets.

## Contents

- [Prerequisites](#prerequisites)
- [Environment variables](#environment-variables)
- [Building](#building)
- [Running](#running)
- [Functional Tests](#functional-tests)
- [Pact Provider Verification](#pact-provider-verification)
- [License](#license)
  
### Prerequisites

- [Open JDK 21](https://openjdk.java.net/)
- [Docker](https://www.docker.com)

#### Environment variables
The following environment variables are required:

| Name                                         | Default | Description                                                                                                                                                                         |
|----------------------------------------------|---------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| DATA_STORE_DB_HOST                           | localhost | Host for database                                                                                                                                                                   |
| DATA_STORE_DB_PORT                           | 5432 | Port for database                                                                                                                                                                   |
| DATA_STORE_DB_USERNAME                       | - | Username for database                                                                                                                                                               |
| DATA_STORE_DB_PASSWORD                       | - | Password for database                                                                                                                                                               |
| DATA_STORE_TOKEN_SECRET                      | `<random string>` | Secret for generating internal JWT tokens for events                                                                                                                                |
| DATA_STORE_IDAM_KEY                          | - | Definition store's IDAM S2S micro-service secret key. This must match the IDAM instance it's being run against.                                                                     |
| DATA_STORE_S2S_AUTHORISED_SERVICES           | ccd_gw | Authorised micro-service names for S2S calls                                                                                                                                        |
| IDAM_USER_URL                                | - | Base URL for IdAM's User API service (idam-app). `http://localhost:4501` for the dockerised local instance or tunneled `dev` instance.                                              |
| IDAM_S2S_URL                                 | - | Base URL for IdAM's S2S API service (service-auth-provider). `http://localhost:4502` for the dockerised local instance or tunneled `dev` instance.                                  |
| USER_PROFILE_HOST                            | - | Base URL for the User Profile service. `http://localhost:4453` for the dockerised local instance.                                                                                   |
| DEFINITION_STORE_HOST                        | - | Base URL for the Definition Store service. `http://localhost:4451` for the dockerised local instance.                                                                               |
| CCD_DOCUMENT_URL_PATTERN                     | - | URL Pattern for documents attachable to cases.                                                                                                                                      |
| AZURE_APPLICATIONINSIGHTS_INSTRUMENTATIONKEY | - | For CNP environment this is provided by the terraform scripts. However any value would do for your local environment.                                                               |
| DATA_STORE_DEFAULT_LOG_LEVEL                 | INFO | Default log level for classes under package uk.gov.hmcts.ccd                                                                                                                        |
| HTTP_CLIENT_MAX_TOTAL                        | 100 | Used for Pooling connection manager; for further information, see https://hc.apache.org/httpcomponents-client-ga/tutorial/html/connmgmt.html                                        |
| HTTP_CLIENT_SECONDS_IDLE_CONNECTION          | 120 | Used for Pooling connection manager; for further information, see https://hc.apache.org/httpcomponents-client-ga/tutorial/html/connmgmt.html                                        |
| HTTP_CLIENT_MAX_CLIENT_PER_ROUTE             | 20 | Used for Pooling connection manager; for further information, see https://hc.apache.org/httpcomponents-client-ga/tutorial/html/connmgmt.html                                        |
| HTTP_CLIENT_VALIDATE_AFTER_INACTIVITY        | 0 | Used for Pooling connection manager; for further information, see https://hc.apache.org/httpcomponents-client-ga/tutorial/html/connmgmt.html                                        |
| HTTP_CLIENT_CONNECTION_TIMEOUT               | 30000 | 30 seconds, Used for Pooling connection manager; for further information, see https://hc.apache.org/httpcomponents-client-ga/tutorial/html/connmgmt.html                            |
| HTTP_CLIENT_CONNECTION_DRAFTS_CREATE_TIMEOUT | 1000 | 1000 milliseconds, Used for Pooling connection manager for create operation for draft store; for further information, see https://hc.apache.org/httpcomponents-client-ga/tutorial/html/connmgmt.html |
| HTTP_CLIENT_CONNECTION_DRAFTS_TIMEOUT        | 500 | 500 milliseconds, Used for Pooling connection manager for draft store; for further information, see https://hc.apache.org/httpcomponents-client-ga/tutorial/html/connmgmt.html      |
| DRAFT_STORE_URL                              | - | Base URL for Draft Store API service. `http://localhost:8800` for the dockerised local instance.                                                                                    |
| DRAFT_ENCRYPTION_KEY                         | - | Draft encryption key. The encryption key used by draft store to encrypt documents with.                                                                                             |
| DRAFT_TTL_DAYS                               | - | Number of days after which the saved draft will be deleted if unmodified.                                                                                                           |
| DRAFT_TTL_DAYS                               | - | Number of days after which the saved draft will be deleted if unmodified.                                                                                                           |

The following environment variables are optional:

| Name                                         | Default            | Description                                   |
|----------------------------------------------|--------------------|-----------------------------------------------|
| ELASTIC_SEARCH_FTA_ENABLED                 | true/false/not set | Enable ElasticSearch FTA (Functional Tests).  |
| GROUP_ACCESS_ENABLED                         | true/false/not set | Enable group access testing (functional tests). |
| ENABLE_CASE_GROUP_ACCESS_FILTERING           | true/false         | Enable case group access filtering.           |

### Building

The project uses [Gradle](https://gradle.org/).

This project uses [TestContainers](https://www.testcontainers.org/usage/database_containers.html#jdbc-url) for the database testing support.
Docker must be installed on the machine you are running tests. 

To build project please execute the following:

```bash
./gradlew clean build
```

### Running

If you want your code to become available to other Docker projects (e.g. for local environment testing), you need to build the image:

```bash
docker-compose build
```

The above will build both the application and database images.  
If you want to build only one of them just specify the name assigned in docker compose file, e.g.:

```bash
docker-compose build ccd-data-store-api
```

When the project has been packaged in `target/` directory, 
you can run it by executing following command:

```bash
docker-compose up
```

As a result the following containers will get created and started:

 - Database exposing port `5452`
 - API exposing ports `4452`

#### Handling database

Database will get initiated when you run `docker-compose up` for the first time by execute all scripts from `database` directory.

You don't need to migrate database manually since migrations are executed every time `docker-compose up` is executed.

You can connect to the database at `http://localhost:5452` with the username and password set in the environment variables.

### Functional Tests
The functional tests are located in `aat` folder. Most of the tests are written using 
befta-fw library, while there are also quite a number of them written using RestAssured. 
The latter group of tests will be decommissioned after the appropriate ones are replaced 
with their new equivalents using befta fw so that the new ones will be 
doing a lot more detailed verifications.  

To find out more about BEFTA Framework, see the repository and its README [here](https://github.com/hmcts/befta-fw).

The BEFTA smoke and functional tasks tear down CASE roles for each scenario's new cases whose references are returned,
even after failed assertions. Creation responses that hide case details because the user lacks read access are
skipped with a warning, as they provide no reference to clean up safely.
This uses `CCD_BEFTA_CASEWORKER_CAA_PWD` and `BEFTA_S2S_CLIENT_SECRET_OF_AAC_MANAGE_CASE_ASSIGNMENT`, already supplied by CI.
Cleanup makes up to three attempts per case on transient failures. Each attempt searches for the remaining roles
before deleting. It tracks which organisations the scenario credited when a user received their first non-creator
role on the case.
If cleanup still fails, the scenario fails. Run its offline regression tests with
`./gradlew roleAssignmentCleanupTest`. Gradle also runs them as part of `check`.
The Jenkins console logs each cleanup URL, JSON request body, response status and response body under
`Role assignment cleanup request` and `Role assignment cleanup response`. Authentication headers are excluded.
Authentication failures identify the failing step (fixture loading, password resolution, IDAM or S2S) and exception type.
Underlying authentication exception messages are excluded because they may contain credentials or tokens.

Scenarios and teardown share an in-process authentication cache. Tokens are reused for at most nine minutes,
or until one minute before JWT expiry when available. Nine minutes is also the fallback for opaque tokens,
based on an assumed ten-minute token lifetime. Transient authentication failures (HTTP 429, 500, 502, 503, 504
and connection failures) receive up to four attempts within a sixty-second retry budget. Retries honour
`Retry-After` where supplied, otherwise using delays of two, four and eight seconds with small jitter.
An exhausted HTTP 429 retry retains its cooldown, so teardown reports the failure without immediately
starting another burst of token requests. Authentication can resume after that cooldown.
Both Jenkins pipelines disable BEFTA's outer authentication retries to avoid nested retry loops.
High-level data setup runs separately with BEFTA's default adapter and retains its existing cache behaviour.
The retry budget does not cancel an HTTP call already in flight; that call uses Feign's network timeouts.

#### Event permission checks

Run `./gradlew eventPermissionFixtureTest` to check the BEFTA fixtures offline. This task also runs under `check`.

For live tests, load the updated BEFTA_MASTER definition with the temporary `[CR-1]` role on `FT_CRUD`.
Run `./gradlew functional -Ptags="@S-131.1 or @F-131A"` against the test environment.

- S-131.1 uses a legacy V1 token and expects V2 to deny submission without event CREATE permission.
- S-131A.1 and S-131A.2 start through V2. Submission returns 404 after the role is removed and 201 while it remains assigned.

#### To Run the Functional Tests (FT)

#####  All Functional Tests
Will run all the FT's:

```bash
./gradlew functional
```

#####  Some Functional Tests
Will run both F-1023 and F-777:

```bash
./gradlew functional -P tags="@F-1023 or @F-777"
```

Will run only S-1023.5:

```bash
./gradlew functional -P tags="@S-1023.5"
```

For remote AAT runs, create or refresh the app runtime file with `./gradlew reloadEnvSecrets -Penv=aat`,
then source `./scripts/aat-env.sh` before running `runRemoteAAT` or `smoke`. The default profile fetches only
the required smoke/base secrets and prints `GROUP_ACCESS_ENABLED`. Set `AAT_ENV_MODE=full` before the full functional
suite.

```bash
az login
./gradlew reloadEnvSecrets -Penv=aat
source ./scripts/aat-env.sh
./scripts/check-remote-env.sh aat
./gradlew runRemoteAAT
./gradlew --no-daemon smoke

AAT_ENV_MODE=full source ./scripts/aat-env.sh
./gradlew --no-daemon functional
```

By default, leave `AAT_DEFINITION_STORE_HOST` unset. Data-store then uses the AAT definition-store URL from
`.aat-remote-env`.

```bash
unset AAT_DEFINITION_STORE_HOST
source ./scripts/aat-env.sh
./gradlew runRemoteAAT
```

To override this and run `ccd-data-store-api` against a local `ccd-definition-store-api` on port `4451`, start
definition-store against AAT with group access enabled, then set `AAT_DEFINITION_STORE_HOST` for data-store:

```bash
cd ../ccd-definition-store-api
az login
./gradlew reloadEnvSecrets -Penv=aat
grep '^ENABLE_CASE_GROUP_ACCESS=' .aat-remote-env
./scripts/check-remote-env.sh aat
./gradlew runRemoteAat
```

Expected:

```text
ENABLE_CASE_GROUP_ACCESS=true
```

```bash
cd ../ccd-data-store-api
export AAT_DEFINITION_STORE_HOST=http://localhost:4451
source ./scripts/aat-env.sh
./scripts/check-remote-env.sh aat
./gradlew runRemoteAAT
```

See `scripts/README.md` for the full data-store remote-run notes and troubleshooting table.


### Pact Provider Verification

Pact provider verification tests are located under `src/contractTest/java/`.

#### Prerequisites

Set up a local Pact Broker using the [Pact Broker Docker documentation](https://github.com/pact-foundation/pact-broker-docker).

The commands below expect the broker to be available directly at `http://localhost:9292`.

#### Run All Pact Provider Verification Tests

Will run all Pact provider verification tests against all of the latest consumer pacts on  `Dev` branch and publish the verification result and provider version to the local Pact Broker:

```bash
PACT_BROKER_FULL_URL=http://localhost:9292 \
PACT_BRANCH_NAME=Dev \
./gradlew -Ppactbroker.enablePending=false \
  -Ppact.verifier.publishResults=true \
  runProviderPactVerification
```

#### Run Specific Pact Provider Verification Test

Will run the `ccdDataStoreAPI_Cases` Pact provider verification tests defined in
`src/contractTest/java/uk/gov/hmcts/ccd/v2/external/controller/CasesControllerProviderTest.java` against the latest
`wa_task_monitor` consumer Pact on the `Dev` branch and publish the verification result and provider version to the
local Pact Broker:

```bash
PACT_BROKER_FULL_URL=http://localhost:9292 \
PACT_BRANCH_NAME=Dev \
./gradlew -Ppactbroker.consumers=wa_task_monitor \
  -Ppactbroker.enablePending=false \
  -Ppact.verifier.publishResults=true \
  runProviderPactVerification \
  --tests 'uk.gov.hmcts.ccd.v2.external.controller.CasesControllerProviderTest'
```

`-Ppactbroker.enablePending=false` disables pending Pacts for this local run, so that a failed pending interaction 
fails the verification.

`-Ppact.verifier.publishResults=true` publishes the verification result to the configured broker.

The local HTML test report is generated at:

```text
build/reports/tests/runProviderPactVerification/index.html
```

When publishing is enabled, the official Pact verification results can also be viewed in the local Pact Broker at
[`http://localhost:9292`](http://localhost:9292).


## LICENSE

This project is licensed under the MIT License - see the [LICENSE](LICENSE.md) file for details.
