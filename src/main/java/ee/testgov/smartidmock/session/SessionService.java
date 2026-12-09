package ee.testgov.smartidmock.session;

import ee.testgov.smartidmock.config.MockConfig;
import ee.testgov.smartidmock.devicelink.CallbackClient;
import ee.testgov.smartidmock.devicelink.DeviceLink;
import ee.testgov.smartidmock.dto.AuthenticationRequest;
import ee.testgov.smartidmock.dto.CertificateResponse;
import ee.testgov.smartidmock.dto.DeviceLinkSessionResponse;
import ee.testgov.smartidmock.dto.SessionCertificate;
import ee.testgov.smartidmock.dto.SessionSignature;
import ee.testgov.smartidmock.dto.SignatureRequest;
import ee.testgov.smartidmock.dto.VerificationCode;
import ee.testgov.smartidmock.http.ForbiddenException;
import ee.testgov.smartidmock.outcome.DocumentNumber;
import ee.testgov.smartidmock.outcome.EndResult;
import ee.testgov.smartidmock.outcome.OutcomeEngine;
import ee.testgov.smartidmock.pki.CertAndKey;
import ee.testgov.smartidmock.pki.CertificateProvider;
import ee.testgov.smartidmock.pki.LeafType;
import ee.testgov.smartidmock.pki.PersonName;
import ee.testgov.smartidmock.signature.AcspV2Payload;
import ee.testgov.smartidmock.signature.Interactions;
import ee.testgov.smartidmock.signature.Signer;
import ee.testgov.smartidmock.signature.VerificationCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Creates sessions from a resolved outcome (cert/signature for OK via {@link CertificateProvider} and
 * {@link Signer}) and answers status queries via a long-poll wait. Notification sessions are finalized
 * at init (time-based); device-link sessions are created pending and finalized by
 * {@link #completeDeviceLink} when the {@code /mock/device-link} trigger arrives.
 */
public final class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);

    private static final long POLL_INTERVAL_MS = 200;
    private static final long MIN_TIMEOUT_MS = 1_000;
    private static final long MAX_TIMEOUT_MS = 120_000;
    /** Used when the client omits {@code timeoutMs}: real Smart-ID picks a value halfway between the bounds. */
    private static final long DEFAULT_TIMEOUT_MS = (MIN_TIMEOUT_MS + MAX_TIMEOUT_MS) / 2;
    /** Upper bound of the callback-url long poll, per SK's automated testing interface spec. */
    private static final long MAX_CALLBACK_TIMEOUT_MS = 30_000;

    private static final String FLOW_TYPE_NOTIFICATION = "Notification";
    private static final String DEFAULT_INTERACTION_TYPE = "displayTextAndPIN";
    private static final String PROTOCOL_RAW_DIGEST = "RAW_DIGEST_SIGNATURE";

    private final SessionStore store;
    private final MockConfig config;
    private final CertificateProvider certificates;
    private final Signer signer;
    private final CallbackClient callbackClient;

    public SessionService(SessionStore store, MockConfig config, CertificateProvider certificates,
                          Signer signer, CallbackClient callbackClient) {
        this.store = store;
        this.config = config;
        this.certificates = certificates;
        this.signer = signer;
        this.callbackClient = callbackClient;
    }

    // ---------------------------------------------------------------- Notification flows

    /** Notification authentication: creates a session and, for OK, an ACSP_V2 signature + certificate. */
    public String initAuthentication(AuthenticationRequest request, OutcomeEngine.Resolution resolution) {
        validateRelyingParty(request.relyingPartyUUID());
        Session session = newNotificationSession(SessionType.AUTHENTICATION, resolution);
        if (resolution.endResult() == EndResult.OK) {
            CertAndKey certAndKey = certificates.forIdentity(DocumentNumber.parse(resolution.documentNumber()), LeafType.AUTH, personName(resolution));
            applyAcspSignature(session, certAndKey, request.relyingPartyName(), request.rpChallenge(),
                    request.interactions(), newUserChallenge(), "", FLOW_TYPE_NOTIFICATION);
        }
        store.save(session);
        return session.sessionId();
    }

    /** Notification signature: creates a session and, for OK, a raw-digest signature + certificate + VC. */
    public SignatureInit initSignature(SignatureRequest request, OutcomeEngine.Resolution resolution) {
        validateRelyingParty(request.relyingPartyUUID());
        Session session = newNotificationSession(SessionType.SIGNATURE, resolution);
        VerificationCode vc = null;
        if (resolution.endResult() == EndResult.OK) {
            CertAndKey certAndKey = certificates.forIdentity(DocumentNumber.parse(resolution.documentNumber()), LeafType.SIGN, personName(resolution));
            applyRawDigestSignature(session, certAndKey, request.digest(), FLOW_TYPE_NOTIFICATION);
            vc = VerificationCodes.fromDigestBase64(request.digest());
        }
        store.save(session);
        return new SignatureInit(session.sessionId(), vc);
    }

    /** Notification certificate choice: creates a session and, for OK, returns the signing certificate. */
    public String initCertificateChoice(String relyingPartyUuid, OutcomeEngine.Resolution resolution) {
        validateRelyingParty(relyingPartyUuid);
        Session session = newNotificationSession(SessionType.CERTIFICATE_CHOICE, resolution);
        if (resolution.endResult() == EndResult.OK) {
            CertAndKey certAndKey = certificates.forIdentity(DocumentNumber.parse(resolution.documentNumber()), LeafType.SIGN, personName(resolution));
            session.cert(certificate(certAndKey));
        }
        store.save(session);
        return session.sessionId();
    }

    // ---------------------------------------------------------------- Device-link flows

    /** Creates a pending device-link authentication session. {@code documentNumber} is null for anonymous. */
    public DeviceLinkSessionResponse initDeviceLinkAuthentication(AuthenticationRequest request, String documentNumber) {
        validateRelyingParty(request.relyingPartyUUID());
        DeviceLinkContext context = deviceLinkContext(request.relyingPartyName(), request.rpChallenge(),
                request.interactions(), null, request.initialCallbackUrl());
        return createDeviceLinkSession(SessionType.AUTHENTICATION, documentNumber, context);
    }

    /** Creates a pending device-link signature session. {@code documentNumber} is required. */
    public DeviceLinkSessionResponse initDeviceLinkSignature(SignatureRequest request, String documentNumber) {
        validateRelyingParty(request.relyingPartyUUID());
        DeviceLinkContext context = deviceLinkContext(request.relyingPartyName(), null,
                request.interactions(), request.digest(), request.initialCallbackUrl());
        return createDeviceLinkSession(SessionType.SIGNATURE, documentNumber, context);
    }

    /** Creates a pending anonymous device-link certificate-choice session. */
    public DeviceLinkSessionResponse initDeviceLinkCertificateChoice(String relyingPartyUuid) {
        validateRelyingParty(relyingPartyUuid);
        DeviceLinkContext context = deviceLinkContext(config.relyingPartyName(), null, null, null, null);
        return createDeviceLinkSession(SessionType.CERTIFICATE_CHOICE, null, context);
    }

    public Optional<Session> findByDeviceLinkToken(String sessionToken) {
        return store.findByDeviceLinkToken(sessionToken);
    }

    /** Synchronous certificate-by-document-number: returns the signing certificate for an identity. */
    public CertificateResponse certificateByDocument(String documentNumber, String relyingPartyUuid, PersonName name) {
        validateRelyingParty(relyingPartyUuid);
        CertAndKey certAndKey = certificates.forIdentity(DocumentNumber.parse(documentNumber), LeafType.SIGN, name);
        return new CertificateResponse("OK", certificate(certAndKey));
    }

    /** Looks up a session for admin inspection. */
    public Optional<Session> findSession(String sessionId) {
        return store.find(sessionId);
    }

    /**
     * Finalizes a pending device-link session from the trigger: computes the certificate/signature
     * for OK and marks the session complete — after {@code COMPLETION_DELAY_MS}, during which
     * it stays {@code RUNNING}. For a same-device OK result it then either fires the
     * callback or, when {@code disableCallbackGet} is set, stores it for
     * {@code GET /mock/device-link/callback-url/{sessionToken}}; both happen at completion, not before.
     * Doesn't wait for the delay itself. Returns the {@link DeviceLinkCompletion}
     * the mock trigger endpoint echoes back to a test harness.
     *
     * @param replacementCallbackUrl if non-blank, overrides the session's {@code initialCallbackUrl} when
     *                               building the final callback (the signed ACSP payload keeps the original)
     */
    public DeviceLinkCompletion completeDeviceLink(Session session, OutcomeEngine.Resolution resolution,
                                   String flowType, String replacementCallbackUrl, String browserCookie,
                                   boolean disableCallbackGet) {
        DeviceLinkContext context = session.deviceLink();
        // The outcome is prepared on a scratch session and swapped in at the end, so a trigger that fails
        // part-way (e.g. the PKI is unreachable) leaves the session exactly as it was.
        Session result = new Session(session.sessionId(), resolution.documentNumber(), session.type(),
                resolution.interaction(), null, null);

        boolean sameDevice = DeviceLink.isSameDevice(flowType);
        String effectiveCallbackUrl = replacementCallbackUrl != null && !replacementCallbackUrl.isBlank()
                ? replacementCallbackUrl : context.initialCallbackUrl();
        // userChallenge is populated for every device-link flow (SK returns it non-empty and the client
        // rejects an empty one); the verifier behind it is only delivered to the RP callback — and thus
        // cross-validated by the RP — for same-device flows.
        String userChallengeVerifier = DeviceLink.newUserChallengeVerifier();
        String userChallenge = DeviceLink.userChallenge(userChallengeVerifier);
        String callbackForPayload = DeviceLink.FLOW_QR.equals(flowType) ? "" : orEmpty(context.initialCallbackUrl());

        if (resolution.endResult() == EndResult.OK) {
            switch (session.type()) {
                case AUTHENTICATION -> {
                    CertAndKey certAndKey = certificates.forIdentity(DocumentNumber.parse(resolution.documentNumber()), LeafType.AUTH, personName(resolution));
                    applyAcspSignature(result, certAndKey, context.relyingPartyName(), context.rpChallenge(),
                            context.interactions(), userChallenge, callbackForPayload, flowType);
                }
                case SIGNATURE -> {
                    CertAndKey certAndKey = certificates.forIdentity(DocumentNumber.parse(resolution.documentNumber()), LeafType.SIGN, personName(resolution));
                    applyRawDigestSignature(result, certAndKey, context.digest(), flowType);
                }
                case CERTIFICATE_CHOICE -> {
                    CertAndKey certAndKey = certificates.forIdentity(DocumentNumber.parse(resolution.documentNumber()), LeafType.SIGN, personName(resolution));
                    result.cert(certificate(certAndKey));
                }
            }
        }

        String sessionSecretDigest = DeviceLink.sessionSecretDigest(context.sessionSecret());
        // Like SK's automated testing interface, the callback is only produced for a successful same-device flow.
        String finalCallbackUrl = sameDevice && resolution.endResult() == EndResult.OK
                && effectiveCallbackUrl != null && !effectiveCallbackUrl.isBlank()
                ? DeviceLink.callbackUrl(effectiveCallbackUrl, userChallengeVerifier, sessionSecretDigest)
                : null;

        // A re-trigger replaces the earlier outcome wholesale: its certificate, signature and withheld
        // callback belong to a different verifier, and possibly a different result.
        PendingCallback pendingCallback = finalCallbackUrl != null && disableCallbackGet
                ? new PendingCallback(finalCallbackUrl, browserCookie) : null;
        Duration delay = config.completionDelay();
        boolean fireCallback = finalCallbackUrl != null && !disableCallbackGet;
        // Fired when the session completes, so whoever receives the callback sees a COMPLETE session.
        // The session schedules it while completing, so concurrent triggers can't leave behind a
        // scheduled callback that belongs to a replaced outcome.
        Supplier<Future<?>> delayedCallback = fireCallback && delay.isPositive()
                ? () -> CompletableFuture.runAsync(
                        () -> callbackClient.fire(finalCallbackUrl, browserCookie),
                        CompletableFuture.delayedExecutor(delay.toMillis(), TimeUnit.MILLISECONDS))
                : null;
        session.complete(result, resolution.endResult().name(), pendingCallback, Instant.now().plus(delay),
                delayedCallback);
        log.info("Device-link {} session {} for {} triggered ({}) -> {} in {} ms",
                session.type(), session.sessionId(), resolution.documentNumber(), flowType,
                resolution.endResult(), delay.toMillis());

        // Only after completing, so whoever receives the callback sees a COMPLETE session.
        if (fireCallback && !delay.isPositive()) {
            callbackClient.fire(finalCallbackUrl, browserCookie);
        }

        return new DeviceLinkCompletion(
                session.sessionId(),
                DeviceLink.extractQueryParam(effectiveCallbackUrl, "value"),
                context.sessionSecret(),
                sessionSecretDigest,
                userChallengeVerifier,
                finalCallbackUrl);
    }

    /**
     * Waits up to {@code timeoutMs} for the withheld callback of the device-link session with the given
     * {@code sessionToken} (see {@link #completeDeviceLink}); empty if none appears in time.
     */
    public Optional<PendingCallback> awaitCallback(String sessionToken, long timeoutMs) {
        return Optional.ofNullable(await(timeoutMs, () -> store.findByDeviceLinkToken(sessionToken)
                .map(session -> session.pendingCallback(Instant.now()))
                .orElse(null)));
    }

    /**
     * Resolves the callback-url long-poll {@code timeoutMs}, matching SK's automated testing interface:
     * missing/blank means answer immediately; a non-numeric value or one outside
     * [0, {@value #MAX_CALLBACK_TIMEOUT_MS}] ms is rejected (→ HTTP 400).
     */
    public static long callbackTimeout(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            long timeout = Long.parseLong(raw.trim());
            if (timeout >= 0 && timeout <= MAX_CALLBACK_TIMEOUT_MS) {
                return timeout;
            }
        } catch (NumberFormatException ignored) {
            // fall through to the rejection below
        }
        throw new IllegalArgumentException("Invalid parameter 'timeoutMs': must be an integer between 0 and "
                + MAX_CALLBACK_TIMEOUT_MS);
    }

    /**
     * The pieces a test harness needs after triggering a device-link session, mirroring the SK 3.1.7
     * same-device callback contract: the {@code sessionID} for the follow-up {@code GET /session/{sessionID}}
     * poll, the {@code value} query parameter of the URL the callback is sent to (the
     * {@code replacementInitialCallbackUrl} when given, else the RP's {@code initialCallbackUrl}), the session secret captured
     * at init, its {@code base64url(SHA-256(...))} digest (the same value delivered to the same-device
     * callback), the generated {@code userChallengeVerifier} (otherwise only delivered to that callback), and
     * the final {@code callbackUrl} ({@code null} unless the flow was same-device with an OK result).
     */
    public record DeviceLinkCompletion(String sessionID, String value, String sessionSecret,
                                       String sessionSecretDigest, String userChallengeVerifier,
                                       String callbackUrl) {
    }

    // ---------------------------------------------------------------- Shared helpers

    private void applyAcspSignature(Session session, CertAndKey certAndKey, String relyingPartyName,
                                    String rpChallenge, String interactions, String userChallenge,
                                    String callbackUrl, String flowTypeDescription) {
        String serverRandom = signer.newServerRandom();
        String rpName = relyingPartyName != null ? relyingPartyName : config.relyingPartyName();
        String interactionTypeUsed = Interactions.firstType(interactions, DEFAULT_INTERACTION_TYPE);
        String interactionsDigest = AcspV2Payload.interactionsDigest(interactions);

        byte[] payload = AcspV2Payload.build(config.schemeName(), serverRandom, orEmpty(rpChallenge),
                userChallenge, rpName, "", interactionsDigest, interactionTypeUsed, callbackUrl, flowTypeDescription);
        String value = signer.signToBase64(certAndKey.privateKey(), payload);

        session.signature(new SessionSignature(value, serverRandom, userChallenge, flowTypeDescription,
                Signer.signatureAlgorithmName(), Signer.pssParameters()));
        session.signatureProtocol(AcspV2Payload.PROTOCOL);
        session.interactionTypeUsed(interactionTypeUsed);
        session.cert(certificate(certAndKey));
    }

    private void applyRawDigestSignature(Session session, CertAndKey certAndKey, String digest, String flowTypeDescription) {
        String value = signer.signToBase64(certAndKey.privateKey(), Signer.utf8(orEmpty(digest)));
        session.signature(new SessionSignature(value, null, null, flowTypeDescription,
                Signer.signatureAlgorithmName(), Signer.pssParameters()));
        session.signatureProtocol(PROTOCOL_RAW_DIGEST);
        session.cert(certificate(certAndKey));
    }

    private Session newNotificationSession(SessionType type, OutcomeEngine.Resolution resolution) {
        Instant now = Instant.now();
        Session session = new Session(UUID.randomUUID().toString(), resolution.documentNumber(), type,
                resolution.interaction(), now.plus(config.completionDelay()), resolution.endResult().name());
        log.info("Notification {} session {} for {} resolved to {}",
                type, session.sessionId(), resolution.documentNumber(), resolution.endResult());
        return session;
    }

    private DeviceLinkContext deviceLinkContext(String relyingPartyName, String rpChallenge,
                                                String interactions, String digest, String initialCallbackUrl) {
        return new DeviceLinkContext(DeviceLink.newSessionToken(), DeviceLink.newSessionSecret(),
                config.deviceLinkBase(), relyingPartyName, rpChallenge, interactions, digest, initialCallbackUrl);
    }

    private DeviceLinkSessionResponse createDeviceLinkSession(SessionType type, String documentNumber, DeviceLinkContext context) {
        // pending: completeAt == null, no endResult yet
        Session session = new Session(UUID.randomUUID().toString(), documentNumber, type, null,
                null, null);
        session.deviceLink(context);
        store.save(session);
        log.info("Device-link {} session {} created (pending) for {}",
                type, session.sessionId(), documentNumber != null ? documentNumber : "anonymous");
        return new DeviceLinkSessionResponse(session.sessionId(), context.sessionToken(),
                context.sessionSecret(), context.deviceLinkBase());
    }

    private static SessionCertificate certificate(CertAndKey certAndKey) {
        return new SessionCertificate(certAndKey.certificateBase64(), certAndKey.certificateLevel());
    }

    // ---------------------------------------------------------------- Status polling

    /**
     * Resolves the long-poll {@code timeoutMs} query parameter, matching the real service: a missing/blank
     * value uses the default (halfway between the bounds); a non-numeric value is rejected (→ HTTP 400);
     * a numeric value is clamped to [{@value #MIN_TIMEOUT_MS}, {@value #MAX_TIMEOUT_MS}] ms.
     */
    public static long clampTimeout(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_TIMEOUT_MS;
        }
        long timeout;
        try {
            timeout = Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid request parameter: 'timeoutMs'");
        }
        return Math.clamp(timeout, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS);
    }

    /**
     * Blocks until the session is complete or {@code timeoutMs} elapses.
     *
     * @return the status view, or {@code null} if no such session exists (caller returns 404)
     */
    public SessionStatusView awaitStatus(String sessionId, long timeoutMs) {
        if (store.find(sessionId).isEmpty()) {
            return null;
        }
        SessionStatusView complete = await(timeoutMs, () -> store.find(sessionId)
                .map(session -> session.completeView(Instant.now()))
                .orElse(null));
        if (complete != null) {
            return complete;
        }
        return store.find(sessionId).isPresent() ? SessionStatusView.running() : null;
    }

    /**
     * Polls {@code probe} every {@value #POLL_INTERVAL_MS} ms until it yields a non-null value or
     * {@code timeoutMs} elapses (probed at least once); returns that value, or {@code null} on timeout.
     */
    private static <T> T await(long timeoutMs, Supplier<T> probe) {
        long deadlineNanos = System.nanoTime() + timeoutMs * 1_000_000L;
        try {
            while (true) {
                T value = probe.get();
                if (value != null) {
                    return value;
                }
                long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0) {
                    return null;
                }
                //noinspection BusyWait -- deliberate 200ms poll of the in-memory store; mock long-poll, not a spin-wait
                Thread.sleep(Math.min(POLL_INTERVAL_MS, remainingMs));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Rejects a request whose relying party UUID is present but does not match the configured one. */
    private void validateRelyingParty(String relyingPartyUuid) {
        if (relyingPartyUuid != null && !relyingPartyUuid.equals(config.relyingPartyUuid())) {
            throw new ForbiddenException("Unknown relying party UUID");
        }
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    /** A fresh non-empty ACSP userChallenge for flows without a same-device verifier (notification). */
    private static String newUserChallenge() {
        return DeviceLink.userChallenge(DeviceLink.newUserChallengeVerifier());
    }

    private static PersonName personName(OutcomeEngine.Resolution resolution) {
        return new PersonName(resolution.givenName(), resolution.surname());
    }

    /** Result of a signature init: the session id and the verification code to display. */
    public record SignatureInit(String sessionId, VerificationCode vc) {
    }
}
