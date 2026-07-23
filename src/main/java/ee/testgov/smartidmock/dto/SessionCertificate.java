package ee.testgov.smartidmock.dto;

/** The {@code cert} object of a completed session status: Base64 DER certificate and its level. */
public record SessionCertificate(String value, String certificateLevel) {
}
