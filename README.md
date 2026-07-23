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

The RP API is under `/smart-id-rp/v3`; the device-link trigger (`POST /mock/device-link`) and the
test-only admin endpoints (`/admin/…`) are included in the same spec. For a quick human view of the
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
| `DEVICE_LINK_BASE`    | `http://localhost:8080/device-link`    | Base URL in device-link init responses |
| `CALLBACK_TLS_INSECURE` | `false`                              | Skip TLS verification on same-device callbacks |

Set `DEVICE_LINK_BASE` to the mock's externally reachable URL when deploying behind another host/port/proxy.

Set `CALLBACK_TLS_INSECURE=true` when the RP's same-device (Web2App/App2App) callback endpoint serves a
self-signed or privately-issued cert (e.g. a local dev proxy) — the mock will skip certificate and hostname
verification when firing that callback. Test use only; leave it `false` in any shared environment.

## Acceptance

`./gradlew build` verifies the mock against SK's own `smart-id-java-client` v3. Full certificate
trust/OCSP validation needs the live PKI — see [docs/acceptance.md](docs/acceptance.md).
