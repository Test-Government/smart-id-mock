package ee.testgov.smartidmock.dto;

/** Synchronous certificate-by-document response, matching the RP API v3 ({@code {state, cert}}). */
public record CertificateResponse(String state, SessionCertificate cert) {
}
