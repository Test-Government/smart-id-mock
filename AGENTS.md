# smart-id-mock — for agents

Guidance for an agent session working with code in this repository. `CLAUDE.md` imports this file.

## Project

`smart-id-mock` — a local/CI drop-in mock of the **Smart-ID RP API v3**, replacing SK's DEMO
service (`https://sid.demo.sk.ee/smart-id-rp/v3/`). Covers both flow families — **notification**
and **device-link** (QR / Web2App / App2App) — for authentication, signing, and certificate
choice, with deterministic outcomes keyed on the Smart-ID test-account document numbers. MIT.

## Read these first

- **`README.md`** — stack, how to run, the full env-var table, and the API surface
  (OpenAPI at `/openapi.json`, Swagger UI at `/docs`). Treat the env-var table as ground truth.
- **`docs/acceptance.md`** — how the mock is validated against SK's own `smart-id-java-client`.

## Key facts that drive the design

- **Certs are not embedded.** The mock fetches Smart-ID leaves/keys at runtime from the sibling
  **[ee-eid-test-pki](https://github.com/Test-Government/ee-eid-test-pki)** management API
  (`PKI_BASE_URL`, default `http://eid-test-pki:8082`) so a client's OCSP/CRL validation resolves
  against that PKI. The two repos are designed to run together (see `docker-compose.yml`).
- **Deterministic outcomes.** `outcome/OutcomeEngine` + `outcome/TestAccounts` map a request's
  document number to a fixed result (success / specific failure), so tests are reproducible.
- **Sessions are in-memory only** (`session/InMemorySessionStore`, Caffeine-backed, TTL via
  `SESSION_TTL_MINUTES`) — state resets on restart, by design.

## Architecture

Javalin app bootstrapped in `Application.java` (route wiring + `@OpenApi` annotations → generated
spec). Packages under `src/main/java/ee/testgov/smartidmock/`:

- `http/` — route handlers, one group per API area (auth, signing, cert choice, session status,
  device-link trigger, `/admin/…`).
- `session/` — `SessionService` over a `SessionStore` (`InMemorySessionStore`); `Session`,
  `SessionType`, status views.
- `outcome/` — deterministic result selection from the test-account registry.
- `signature/`, `pki/` — signature construction and the client that pulls certs/keys from the PKI.
- `devicelink/` — device-link URL construction + callback client.
- `dto/` — request/response records. `config/MockConfig` — env-var config.

Tests are **Spock** (Groovy) + rest-assured under `src/test/groovy/…`; `./gradlew build` also runs
acceptance checks driven by SK's `smart-id-java-client`.

## Build & verify

Java 25 (Gradle toolchain pins `JavaLanguageVersion.of(25)`). `devbox.json` has that JDK: where no
Java 25 is installed, prefix the commands with `devbox run --`. On Windows, run via the wrapper:

```bash
./gradlew build              # compile + test (Spock + acceptance)
./gradlew run                # serve on :8080
curl localhost:8080/health   # {"status":"ok"}
docker compose up --build    # mock + eid-test-pki together
```

## Helm chart & gate

`helm/smart-id-mock` deploys the mock on Kubernetes (one pod, `Recreate`, Pod Security "restricted"),
modelled on the sibling mobile-id-mock and ee-eid-test-pki charts. `devbox run ci` (`scripts/ci.sh` →
`scripts/chart.sh`) is the gate: gitleaks, shellcheck, hadolint, actionlint, zizmor (`.github/zizmor.yml`), then the chart
is linted, rendered, validated, unit-tested (`helm/smart-id-mock/tests`) and compared with the mock, and
last `./gradlew build` with the committed `docs/openapi.json` held to what the build writes. It needs
devbox (Linux/WSL), not Docker. `devbox run e2e` (`scripts/e2e.sh`, `e2e/`) is the cluster half and
does need Docker: the image built, the PKI's published chart and this chart on a kind cluster, asked
through a node port. `e2e/kind-cluster.yaml` pins the node image of the kind in `devbox.lock`; the gate
fails when the two differ. Things the gate holds together — change them in the same commit:

- A new env var in `MockConfig` needs a key under `config` in `values.yaml` + `values.schema.json` and a
  row in the README's env-var table (same default in all three).
- `version`/`appVersion` in `Chart.yaml` equal `version` in `build.gradle.kts`.
- `security.runAsUser`/`runAsGroup` equal `USER` in the `Dockerfile`.
- `helm/smart-id-mock/README.md` is generated: edit `README.md.gotmpl` or the `# --` comments in
  `values.yaml`, then run `devbox run -- helm-docs --chart-search-root helm`.

## Conventions

- **LF line endings are enforced** via `.gitattributes` (`gradlew`, `*.sh`, `Dockerfile` must stay
  LF — a CRLF shebang breaks the Linux Docker build). Don't let an editor rewrite them to CRLF.
- **`GET /metrics`** (`metrics/MockMetrics`) uses the names and buckets of mobile-id-mock's; a label
  never holds a document number, a session id or a path a caller wrote (`MetricsSpec`). The chart's
  `metricsPath` helper is held to `MockMetrics.PATH` by the gate.
- **`docs/openapi.json` is generated** on every build from `@OpenApi` annotations — never hand-edit.

## Docker & CI

Multi-stage `Dockerfile`: full JDK builds via `installDist`, then a **JRE-on-Alpine** runtime
(~355 MB image) that ships busybox `wget` for the baked `HEALTHCHECK` against `/health`. Base images
are pinned to a patch build and its digest, the same JDK version as `devbox.lock` has. The image runs as the numeric user `65532`.
`.github/workflows/ci.yml` runs `gate` (the organisation's shared `devbox run ci` job, which also runs
`./gradlew build`) on every push/PR, then a gated `publish` job pushes a multi-arch (amd64+arm64) image to
`ghcr.io/test-government/smart-id-mock` on `main` and `v*` tags (never on PRs, never by hand, never on a
re-run; tags `sha-<commit>` and the version, no `latest`), and a `chart` job pushes
the Helm chart for that image to `oci://ghcr.io/test-government/charts/smart-id-mock`
(`scripts/chart-publish.sh`). GHA layer cache is enabled. This mirrors the sibling PKI repo's pipeline.
