# smart-id-mock

Local/CI drop-in mock of the [Smart-ID RP API v3](https://sk-eid.github.io/smart-id-documentation/index.html),
replacing SK's DEMO service (`https://sid.demo.sk.ee/smart-id-rp/v3/`). Covers both flow families —
**notification** and **device-link** (QR / Web2App / App2App) — for authentication, signing, and
certificate choice, with deterministic outcomes keyed on the Smart-ID test-account document numbers.

## Stack

Java 25 · Javalin · Jackson · BouncyCastle · Caffeine (in-memory sessions) · Gradle · Docker.
Tests: Spock + rest-assured.

Certificates aren't embedded: the mock fetches Smart-ID leaves/keys at runtime from
[ee-eid-test-pki](https://github.com/Test-Government/ee-eid-test-pki) (sibling container), so
client OCSP/CRL validation resolves against that PKI.

## Run

```bash
./gradlew build              # compile + test
./gradlew run                # serve on :8080
curl localhost:8080/health   # {"status":"ok"}
docker compose up --build    # mock + eid-test-pki together
```

## API

Every endpoint is described by the OpenAPI spec, generated from the code (`@OpenApi` annotations) and
served live at `/openapi.json` with **Swagger UI at `/docs`** (e.g. <http://localhost:8080/docs>). A
committed copy at [`docs/openapi.json`](docs/openapi.json) is regenerated on every build — don't edit it
by hand.

The RP API is under `/smart-id-rp/v3`; the device-link trigger (`POST /mock/device-link`), its
callback-url long poll (`GET /mock/device-link/callback-url/{sessionToken}`) and the test-only admin
endpoints (`/admin/…`) are included in the same spec.

The `/mock/device-link` pair follows SK's DEMO
[automated testing interface](https://sk-eid.github.io/smart-id-documentation/rp-api/device_link_test_endpoint.html):
the trigger body is `{documentNumber, deviceLink, browserCookie?, replacementInitialCallbackUrl?,
disableCallbackGetRequest?}`, and the flow type comes from the link's `deviceLinkType` (`QR` / `Web2App` /
`App2App`). As on DEMO, `documentNumber` is always mandatory and `browserCookie` is mandatory for
Web2App/App2App; a session started for a specific identity keeps it, so the body's `documentNumber` only
decides the outcome of an anonymous session. The link must have the documented structure
(`deviceLinkType`, `elapsedSeconds` for QR only, `sessionToken`, `sessionType` matching the session,
`version`, `lang`, `authCode`) or the trigger answers 400; the `authCode` value itself isn't verified.
The body field `initialCallbackUrl`, accepted by earlier versions of the mock, is rejected with a 400
that points to `replacementInitialCallbackUrl`. A session can be triggered again, which replaces its
earlier result. For a successful same-device flow the mock GETs the RP callback itself. If
`disableCallbackGetRequest` is `true`, it doesn't; instead it serves `{callbackUrl, browserCookie}` from the
callback-url endpoint (`timeoutMs` 0–30000, default immediate; 404 when there's nothing to return).
`replacementInitialCallbackUrl` replaces the session's `initialCallbackUrl` as the callback target only, so
the signed ACSP payload keeps the original. As an extension to SK, the trigger response echoes `sessionID`,
`sessionSecret`, `sessionSecretDigest`, `userChallengeVerifier` and the final `callbackUrl`. For a quick human view of the
configured test accounts there's a filterable/sortable HTML table at `/admin/accounts.html`.

## Configuration

| Env var               | Default                                | Purpose                                |
| --------------------- | -------------------------------------- | -------------------------------------- |
| `PORT`                | `8080`                                 | HTTP port                              |
| `PKI_BASE_URL`        | `http://eid-test-pki:8082`             | ee-eid-test-pki management API         |
| `RP_UUID`             | `00000000-0000-4000-8000-000000000000` | DEMO relying party UUID                |
| `RP_NAME`             | `DEMO`                                 | DEMO relying party name                |
| `COMPLETION_DELAY_MS` | `1000`                                 | Delay before a session completes       |
| `SESSION_TTL_MINUTES` | `5`                                    | In-memory session retention            |
| `SCHEME_NAME`         | `smart-id-demo`                        | Scheme name in the signed authentication payload |
| `DEVICE_LINK_BASE`    | `http://localhost:8080/device-link`    | Base URL in device-link init responses |
| `CALLBACK_TLS_INSECURE` | `false`                              | Skip TLS verification on same-device callbacks |

Set `DEVICE_LINK_BASE` to the mock's externally reachable URL when deploying behind another host/port/proxy.

`COMPLETION_DELAY_MS` simulates the user's response time. A notification session completes that long after
it is started. A device-link session completes that long after `POST /mock/device-link` (which still answers
immediately): until then it stays `RUNNING`, so `GET /session/{sessionID}` long-polls as it would against a
real user. The same-device callback — fired by the mock or served from the callback-url endpoint — is held
back until the session completes. Re-triggering a session restarts the delay and drops the earlier trigger's
unfired callback.

Set `CALLBACK_TLS_INSECURE=true` when the RP's same-device (Web2App/App2App) callback endpoint serves a
self-signed or privately-issued cert (e.g. a local dev proxy) — the mock will skip certificate and hostname
verification when firing that callback. Test use only; leave it `false` in any shared environment.

## Metrics

`GET /metrics` answers in the Prometheus text format, always, on the mock's one port. The names
are those the Mobile-ID mock uses for the same thing, so one dashboard reads both.

| Name | What |
|---|---|
| `http_server_requests_seconds` | Histogram of every answered request, by `method`, `uri` and `status`. `uri` is the route (`/smart-id-rp/v3/session/{sessionId}`), never a concrete path: no document number and no session id is in a label. A path that is no route is `NOT_FOUND`. A status poll is in it with the time it was held open. |
| `mock_sessions_live` | Sessions the mock holds: created and not yet past their retention. |
| `mock_pki_requests_seconds` | Histogram of the mock's requests to ee-eid-test-pki, by `operation` (`issue`, `fetch`) and `outcome` (`success`, `error`, `timeout`). All six series are there from the start, at 0. The mock sets no timeout on these requests, so `timeout` stays 0: a PKI that does not answer holds the request. |
| `process_cpu_seconds_total`, `process_resident_memory_bytes`, `jvm_*`, `process_*`, `system_*` | The process and the JVM. |

A scrape is neither counted nor logged. The Mobile-ID mock's `mock_sessions_evicted_total` and
`mock_status_polls_open` are not here: this mock's store has no bound, and it does not count
open polls. The chart can tell a Prometheus about the endpoint (`helm/smart-id-mock/README.md`,
"Metrics").

## On Kubernetes

[`helm/smart-id-mock`](helm/smart-id-mock/README.md) is a Helm chart for the mock: one pod, a Service,
the configuration above as values. Its README has the values, what the chart needs (a test PKI, an
image) and its limits. It follows the charts of the sibling
[mobile-id-mock](https://github.com/Test-Government/mobile-id-mock) and
[ee-eid-test-pki](https://github.com/Test-Government/ee-eid-test-pki).

```bash
helm install sid ./helm/smart-id-mock \
  --set pki.baseUrl=http://<pki service>.<namespace>.svc:8082 \
  --set image.tag=sha-<short commit>
```

`devbox run ci` ([devbox](https://www.jetify.com/devbox), `scripts/ci.sh`) lints, renders, validates and
unit-tests the chart without a cluster and checks that it agrees with the mock: the variables it sets
and their defaults, the version, the image's user. It also scans for secrets, lints the scripts, the `Dockerfile` and the
workflow, and builds and tests the mock (`./gradlew build`): Devbox provides the JDK 25 that needs, and
with a JDK 25 of your own `./gradlew` works without Devbox.

`devbox run e2e` (`scripts/e2e.sh`) is the cluster half and needs a Docker daemon: it builds the image,
installs the test PKI and the chart on a kind cluster, in a namespace that enforces the Pod Security
"restricted" profile, and asks the mock through a node port: a refusing account, an OK account whose
certificate chains to the PKI's root, an upgrade and a rollback, and `/metrics`. CI publishes the chart to `oci://ghcr.io/test-government/charts/smart-id-mock` together with
the image, with that image's tag and digest as its defaults: `x.y.z-dev.<time>.g<commit>` for a push to
`main`, `x.y.z` for a tag `vx.y.z`.

## Acceptance

`./gradlew build` verifies the mock against SK's own `smart-id-java-client` v3. Full certificate
trust/OCSP validation needs the live PKI — see [docs/acceptance.md](docs/acceptance.md).
