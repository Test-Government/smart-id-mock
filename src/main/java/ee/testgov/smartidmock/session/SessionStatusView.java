package ee.testgov.smartidmock.session;

import ee.testgov.smartidmock.dto.SessionCertificate;
import ee.testgov.smartidmock.dto.SessionSignature;

/**
 * JSON body for {@code GET /session/{id}}, matching RP API v3. While running only {@code state}
 * is set; on completion {@code result} and the sibling signature/cert fields are populated. Null
 * fields are omitted by the Jackson mapper.
 */
public record SessionStatusView(
        String state,
        Result result,
        String signatureProtocol,
        SessionSignature signature,
        SessionCertificate cert,
        String interactionTypeUsed) {

    public record Result(String endResult, String documentNumber, Details details) {
    }

    public record Details(String interaction) {
    }

    public static SessionStatusView running() {
        return new SessionStatusView("RUNNING", null, null, null, null, null);
    }

    public static SessionStatusView complete(Session session) {
        Details details = session.interaction() == null ? null : new Details(session.interaction());
        Result result = new Result(session.endResult(), session.documentNumber(), details);
        return new SessionStatusView(
                "COMPLETE",
                result,
                session.signatureProtocol(),
                session.signature(),
                session.cert(),
                session.interactionTypeUsed());
    }
}
