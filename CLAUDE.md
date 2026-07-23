# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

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

Java 25 (Gradle toolchain pins `JavaLanguageVersion.of(25)`). On Windows, run via the wrapper:

```bash
./gradlew build              # compile + test (Spock + acceptance)
./gradlew run                # serve on :8080
curl localhost:8080/health   # {"status":"ok"}
docker compose up --build    # mock + eid-test-pki together
```

## Conventions

- **LF line endings are enforced** via `.gitattributes` (`gradlew`, `*.sh`, `Dockerfile` must stay
  LF — a CRLF shebang breaks the Linux Docker build). Don't let an editor rewrite them to CRLF.
- **`docs/openapi.json` is generated** on every build from `@OpenApi` annotations — never hand-edit.

## Docker & CI

Multi-stage `Dockerfile`: full JDK builds via `installDist`, then a **JRE-on-Alpine** runtime
(~355 MB image) that ships busybox `wget` for the baked `HEALTHCHECK` against `/health`. Base tags
are pinned to a patch build for reproducibility. `.github/workflows/ci.yml` runs `test` on every
push/PR, then a gated `publish` job pushes a multi-arch (amd64+arm64) image to
`ghcr.io/test-government/smart-id-mock` on `main` and `v*` tags (never on PRs). GHA layer cache is
enabled. This mirrors the sibling PKI repo's pipeline.
