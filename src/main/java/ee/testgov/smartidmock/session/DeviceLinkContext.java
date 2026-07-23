package ee.testgov.smartidmock.session;

/**
 * State captured at device-link init, needed to finalize the session when the
 * {@code /mock/device-link} trigger arrives.
 */
public record DeviceLinkContext(
        String sessionToken,
        String sessionSecret,
        String deviceLinkBase,
        String relyingPartyName,
        String rpChallenge,
        String interactions,
        String digest,
        String initialCallbackUrl) {
}
