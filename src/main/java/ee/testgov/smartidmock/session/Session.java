package ee.testgov.smartidmock.session;

import ee.testgov.smartidmock.dto.SessionCertificate;
import ee.testgov.smartidmock.dto.SessionSignature;

import java.time.Instant;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/**
 * A Smart-ID session. Notification sessions are time-based ({@link #completeAt} set at creation:
 * {@code RUNNING} until then, {@code COMPLETE} after). Device-link sessions start pending
 * ({@code completeAt == null}) and are finalized by the {@code /mock/device-link} trigger via
 * {@link #complete}, which may set a completion time in the future.
 */
public final class Session {

    private final String sessionId;
    private final SessionType type;
    private final String boundDocumentNumber;

    private volatile String documentNumber;
    private volatile String interaction;
    private volatile Instant completeAt;
    private volatile String endResult;

    private volatile SessionCertificate cert;
    private volatile SessionSignature signature;
    private volatile String signatureProtocol;
    private volatile String interactionTypeUsed;
    private volatile DeviceLinkContext deviceLink;
    private volatile PendingCallback pendingCallback;
    /** The not-yet-fired callback of the latest trigger, if it was delayed; guarded by this session's monitor. */
    private Future<?> scheduledCallback;

    public Session(String sessionId, String documentNumber, SessionType type, String interaction,
                   Instant completeAt, String endResult) {
        this.sessionId = sessionId;
        this.boundDocumentNumber = documentNumber;
        this.documentNumber = documentNumber;
        this.type = type;
        this.interaction = interaction;
        this.completeAt = completeAt;
        this.endResult = endResult;
    }

    public String sessionId() {
        return sessionId;
    }

    public SessionType type() {
        return type;
    }

    /**
     * The document number the session was created for; {@code null} for an anonymous session, whose
     * {@link #documentNumber()} is only filled in by the device-link trigger.
     */
    public String boundDocumentNumber() {
        return boundDocumentNumber;
    }

    public String documentNumber() {
        return documentNumber;
    }

    public void documentNumber(String documentNumber) {
        this.documentNumber = documentNumber;
    }

    /** The refused interaction type for {@code USER_REFUSED_INTERACTION} outcomes, else {@code null}. */
    public String interaction() {
        return interaction;
    }

    public void interaction(String interaction) {
        this.interaction = interaction;
    }

    public String endResult() {
        return endResult;
    }

    public SessionCertificate cert() {
        return cert;
    }

    public void cert(SessionCertificate cert) {
        this.cert = cert;
    }

    public SessionSignature signature() {
        return signature;
    }

    public void signature(SessionSignature signature) {
        this.signature = signature;
    }

    public String signatureProtocol() {
        return signatureProtocol;
    }

    public void signatureProtocol(String signatureProtocol) {
        this.signatureProtocol = signatureProtocol;
    }

    public String interactionTypeUsed() {
        return interactionTypeUsed;
    }

    public void interactionTypeUsed(String interactionTypeUsed) {
        this.interactionTypeUsed = interactionTypeUsed;
    }

    public DeviceLinkContext deviceLink() {
        return deviceLink;
    }

    public void deviceLink(DeviceLinkContext deviceLink) {
        this.deviceLink = deviceLink;
    }

    /**
     * The final callback the mock withheld because the trigger set {@code disableCallbackGetRequest},
     * served by {@code GET /mock/device-link/callback-url/{sessionToken}}; {@code null} otherwise, and
     * while the session is still running (the callback only exists once the user has finished).
     */
    public synchronized PendingCallback pendingCallback(Instant now) {
        return isComplete(now) ? pendingCallback : null;
    }

    /**
     * Completes a device-link session at {@code completeAt} (now, or later to simulate the user's
     * response time), replacing its whole outcome with the one prepared in
     * {@code result} (document number, interaction, certificate, signature). Nothing of an earlier
     * trigger survives, including a callback it scheduled but hasn't fired yet. Holds the session's
     * monitor, so a reader that also holds it (see
     * {@link #completeView}) sees either the old outcome or the new one, never a mix.
     *
     * @param delayedCallback schedules this outcome's callback for {@code completeAt} and returns its
     *                        handle, so a later trigger can cancel it; {@code null} if there is none to delay
     */
    public synchronized void complete(Session result, String endResult, PendingCallback pendingCallback,
                                      Instant completeAt, Supplier<Future<?>> delayedCallback) {
        if (scheduledCallback != null) {
            scheduledCallback.cancel(false);
        }
        scheduledCallback = delayedCallback != null ? delayedCallback.get() : null;
        this.documentNumber = result.documentNumber;
        this.interaction = result.interaction;
        this.cert = result.cert;
        this.signature = result.signature;
        this.signatureProtocol = result.signatureProtocol;
        this.interactionTypeUsed = result.interactionTypeUsed;
        this.pendingCallback = pendingCallback;
        this.endResult = endResult;
        this.completeAt = completeAt;
    }

    /**
     * The status view of a complete session, or {@code null} while it is still running. Synchronized like
     * {@link #complete}, so a concurrent device-link re-trigger can't be observed half-applied.
     */
    public synchronized SessionStatusView completeView(Instant now) {
        return isComplete(now) ? SessionStatusView.complete(this) : null;
    }

    /** A session is complete once it has a completion time that has been reached. */
    public boolean isComplete(Instant now) {
        return completeAt != null && !now.isBefore(completeAt);
    }
}
