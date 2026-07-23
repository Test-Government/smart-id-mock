package ee.testgov.smartidmock.session;

/** Which RP API v3 flow created the session. Drives the result envelope produced on completion. */
public enum SessionType {
    AUTHENTICATION,
    SIGNATURE,
    CERTIFICATE_CHOICE
}
