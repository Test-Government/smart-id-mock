package ee.testgov.smartidmock.devicelink;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Device-link helpers: token/secret generation in the RP client's expected formats, plus the SHA-256
 * digests for the same-device callback ({@code userChallenge} from the verifier, {@code sessionSecretDigest}
 * from the session secret).
 */
public final class DeviceLink {

    /** Cross-device (QR) vs same-device (Web2App/App2App) flow types, by their wire values. */
    public static final String FLOW_QR = "QR";
    public static final String FLOW_WEB2APP = "Web2App";
    public static final String FLOW_APP2APP = "App2App";

    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private DeviceLink() {
    }

    /** 24 alphanumeric characters (matches {@code ^[A-Za-z0-9]{24}$}). */
    public static String newSessionToken() {
        StringBuilder sb = new StringBuilder(24);
        for (int i = 0; i < 24; i++) {
            sb.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return sb.toString();
    }

    /** 24 Base64 characters = 18 random bytes, no padding (matches {@code ^[A-Za-z0-9+/]{24}$}). */
    public static String newSessionSecret() {
        byte[] bytes = new byte[18];
        RANDOM.nextBytes(bytes);
        return Base64.getEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A random URL-safe user challenge verifier (sent to the RP callback for same-device flows). */
    public static String newUserChallengeVerifier() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** {@code base64url(SHA-256(userChallengeVerifier))} — the value carried in the signature. */
    public static String userChallenge(String userChallengeVerifier) {
        return base64UrlSha256(userChallengeVerifier.getBytes(StandardCharsets.UTF_8));
    }

    /** {@code base64url(SHA-256(base64Decode(sessionSecret)))} — sent to the RP callback. */
    public static String sessionSecretDigest(String sessionSecret) {
        return base64UrlSha256(Base64.getDecoder().decode(sessionSecret));
    }

    public static boolean isSameDevice(String flowType) {
        return FLOW_WEB2APP.equals(flowType) || FLOW_APP2APP.equals(flowType);
    }

    /** Extracts the {@code sessionToken} query parameter from a device link URL, or {@code null}. */
    public static String extractSessionToken(String deviceLink) {
        return extractQueryParam(deviceLink, "sessionToken");
    }

    /**
     * Extracts a named query parameter's (percent-decoded) value from a URL, or {@code null} if the URL
     * is missing/invalid or has no such parameter. Parses the raw query so an encoded {@code &} inside a
     * value doesn't split the pair, and preserves a literal {@code +} (query values here are opaque RP
     * tokens, not form-encoded, so {@code +} must not become a space).
     */
    public static String extractQueryParam(String url, String name) {
        if (url == null) {
            return null;
        }
        try {
            String query = URI.create(url).getRawQuery();
            if (query == null) {
                return null;
            }
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && name.equals(pair.substring(0, eq))) {
                    String raw = pair.substring(eq + 1).replace("+", "%2B");
                    return URLDecoder.decode(raw, StandardCharsets.UTF_8);
                }
            }
        } catch (IllegalArgumentException ignored) {
            // not a valid URI
        }
        return null;
    }

    private static String base64UrlSha256(byte[] input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
