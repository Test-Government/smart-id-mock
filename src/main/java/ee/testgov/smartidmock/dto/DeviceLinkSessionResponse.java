package ee.testgov.smartidmock.dto;

/**
 * Device-link init response (RP API v3). {@code deviceLinkBase} + {@code sessionToken} build the
 * device link URL; {@code sessionSecret} (Base64) is the HMAC key for the authCode.
 */
public record DeviceLinkSessionResponse(String sessionID, String sessionToken, String sessionSecret, String deviceLinkBase) {
}
