# smart-id-mock — roadmap

Proposed future features. Not scheduled; this captures intent, a sketch of the approach, and the open
questions so the work can start from facts rather than re-discovery.

## 1. Serve over HTTPS

**Why.** Real DEMO is HTTPS; some clients require TLS; browsers force HTTPS for certain hostnames
(HSTS-preloaded `.dev`/`.app`) and block some ports. Serving TLS makes the mock a closer drop-in.

**Approach.**
- Add TLS to the embedded Jetty — via Javalin's `io.javalin.community.ssl:ssl-plugin`, or configure the
  Jetty connector directly.
- Certificate: generate a self-signed cert at startup (BouncyCastle is already a dependency) or load a
  keystore. Config via env: `TLS_ENABLED`, `TLS_PORT` (e.g. `8443`), optional `TLS_KEYSTORE_PATH` /
  `TLS_KEYSTORE_PASSWORD` (self-signed when absent).
- Keep plain HTTP available (dual connector) or make it HTTPS-only behind the flag.

**Considerations.** Clients must trust the self-signed cert (document how, or print its fingerprint at
startup); `DEVICE_LINK_BASE` should switch to `https://…` when TLS is on.

**Effort:** S–M.

## 2. DEMO drift-detection tooling

**Why.** Keep the mock aligned as SK changes DEMO test accounts, outcomes, names, or cert profiles. Also
the source of truth for account names / DOB.

**Approach.** A network-gated `demoSync` Gradle task (Spock spec, skipped in normal CI) that hits real
DEMO and diffs against the mock, with two modes: `check` (fail on drift) and `harvest` (print current
DEMO data to update `TestAccounts`).

**What is checkable headlessly** (verified this session):
- **Negative-outcome accounts auto-complete** server-side → verify `endResult` + interaction mappings
  against `TestAccounts` (e.g. `30403039917` → USER_REFUSED, `30403039983` → TIMEOUT).
- **Notification OK accounts auto-complete** via `POST signature/certificate-choice/notification/etsi/{id}`
  → poll session status → decode the returned cert: subject given/surname, `id-pda-dateOfBirth`
  (derived from the personal code), cert level. Diff against the mock's issued cert for the same account.
- **Device-link OK accounts need the Smart-ID DEMO app** → cannot be driven headlessly; mark as manual.

**Known facts (this session).**
- DEMO v3 base: `https://sid.demo.sk.ee/smart-id-rp/v3`; RP UUID `00000000-0000-4000-8000-000000000000`,
  name `DEMO`.
- OK accounts currently issue as given `OK`, surname `TEST`; DOB is encoded in the personal code.
- Certificate-choice does **not** auto-complete for device-link accounts; notification does.

**Considerations.** External network + external service — run on a schedule (cron), not per-PR;
device-link coverage stays manual.

**Effort:** M.

## 3. Proxy / passthrough mode

**Why.** Optionally forward to real DEMO instead of mocking — for A/B comparison, exercising flows the
mock doesn't fully cover (device-link with the app), or validating a client against real SK without
changing its base URL.

**Approach.**
- A flag (`PROXY_TO_DEMO=true`, and/or a per-request header) that, when set, forwards RP API requests to
  `https://sid.demo.sk.ee/smart-id-rp/v3/…` and returns SK's response verbatim (status + body).
- Reuse the shared DEMO client from feature #2.
- Scope: proxy only the RP API (`/smart-id-rp/v3/**`); never proxy `/admin/**`, `/mock/**`, `/health`,
  `/docs`.

**Open questions.**
- RP credentials: pass through the client's, or inject DEMO's? (the client must use DEMO-valid creds).
- In proxy mode the mock's `/mock/device-link` endpoints (trigger + callback-url) would target the mock's
  own sessions, not DEMO's. Device-link completion would either be forwarded to DEMO's
  `https://sid.demo.sk.ee/mock/device-link` or fall back to the real app.
- Middle ground worth considering: **selective proxy** — serve known accounts from the mock and forward
  only unknown ones to DEMO (instead of returning 404).
- TLS to DEMO, timeouts, error mapping.

**Effort:** L (largest); depends on the shared DEMO client from #2.

## 4. Relying Party restriction (UUID + name)

**Why.** Real SK rejects requests whose `relyingPartyUUID` / `relyingPartyName` aren't a registered pair.
The mock currently validates **only the UUID** against the configured value (→ 403); `relyingPartyName`
is ignored, and absent fields skip validation.

**Approach.** Validate the `(relyingPartyUUID, relyingPartyName)` pair against the configured RP (and
optionally a small allow-list of pairs). Return the same status the real service does on mismatch.

**Considerations.** Confirm real SK's exact responses (bad UUID vs bad name vs unregistered pair; missing
fields). Decide whether the RP fields become mandatory.

**Effort:** S.

## 5. Separately configurable TIMEOUT response time

**Why.** The TIMEOUT test account (`30403039983`) currently completes as `TIMEOUT` after
`COMPLETION_DELAY_MS` (default 1s) — the same delay as every other outcome. Real SK lets the session run
and only times out after a longer period. A distinct, configurable timeout-response delay makes TIMEOUT
simulation realistic while staying testable without waiting minutes.

**Approach.** A separate setting (env `TIMEOUT_RESPONSE_MS`) used only for TIMEOUT-outcome sessions'
`completeAt`; the session stays `RUNNING` until it elapses. (Checked: no separate setting today — only
`COMPLETION_DELAY_MS`.)

**Effort:** S.

## 6. Configure delay & expiration over the admin API

**Why.** `COMPLETION_DELAY_MS` and `SESSION_TTL_MINUTES` are env-only, fixed at startup. Tuning them at
runtime speeds up test setup (raise the delay to observe `RUNNING`, shorten it to complete fast).
(Checked: not possible today — `MockConfig` is an immutable record read once at boot.)

**Approach.** `GET`/`PUT /admin/config` over a small mutable runtime-settings holder for the tunable
fields (completion delay, timeout-response delay from #5, session TTL); env values stay as defaults.

**Considerations.** `SESSION_TTL` drives the Caffeine cache expiry set at store construction — changing it
at runtime means reconfiguring/rebuilding the cache.

**Effort:** M.

## Shared building block

Features 2 and 3 both need a small **DEMO HTTP client** (base URL, RP creds, cert-choice / auth /
session-status calls, certificate decoding). Build it once and reuse across both.
