package ee.testgov.smartidmock.session;

import ee.testgov.smartidmock.dto.SessionCertificate;
import ee.testgov.smartidmock.dto.SessionSignature;

import java.time.Instant;

/**
 * A Smart-ID session. Notification sessions are time-based ({@link #completeAt} set at creation:
 * {@code RUNNING} until then, {@code COMPLETE} after). Device-link sessions start pending
 * ({@code completeAt == null}) and are finalized by the {@code /mock/device-link} trigger via
 * {@link #finalizeNow}.
 */
public final class Session {

    private final String sessionId;
    private final SessionType type;

    private volatile String documentNumber;
    private volatile String interaction;
    private volatile Instant completeAt;
    private volatile String endResult;

    private volatile SessionCertificate cert;
    private volatile SessionSignature signature;
    private volatile String signatureProtocol;
    private volatile String interactionTypeUsed;
    private volatile DeviceLinkContext deviceLink;

    public Session(String sessionId, String documentNumber, SessionType type, String interaction,
                   Instant completeAt, String endResult) {
        this.sessionId = sessionId;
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

    /** Marks a pending (device-link) session complete now with the given end result. */
    public void finalizeNow(String endResult) {
        this.endResult = endResult;
        this.completeAt = Instant.now();
    }

    /** A session is complete once it has a completion time that has been reached. */
    public boolean isComplete(Instant now) {
        return completeAt != null && !now.isBefore(completeAt);
    }
}
