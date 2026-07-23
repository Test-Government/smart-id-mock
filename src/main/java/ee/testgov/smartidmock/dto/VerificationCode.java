package ee.testgov.smartidmock.dto;

/** Verification code returned in a signature-notification init response ({@code {type, value}}). */
public record VerificationCode(String type, String value) {
}
