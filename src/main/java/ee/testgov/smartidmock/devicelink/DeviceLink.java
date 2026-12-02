package ee.testgov.smartidmock.devicelink;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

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

    /** The {@code sessionType} values a device link can carry. */
    public static final String SESSION_TYPE_AUTH = "auth";
    public static final String SESSION_TYPE_SIGN = "sign";
    public static final String SESSION_TYPE_CERT = "cert";
    private static final Set<String> SESSION_TYPES = Set.of(SESSION_TYPE_AUTH, SESSION_TYPE_SIGN, SESSION_TYPE_CERT);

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

    /** The parts of a submitted device link the mock acts on. */
    public record Parsed(String flowType, String sessionToken, String sessionType) {
    }

    /**
     * Checks a submitted device link has the structure SK documents —
     * {@code deviceLinkType, [elapsedSeconds,] sessionToken, sessionType, version, lang, authCode}, with
     * {@code elapsedSeconds} present only in the QR flow — and returns the parts the mock uses. Parameter
     * order and the {@code authCode} value are not checked.
     *
     * @throws IllegalArgumentException naming the first offending query parameter (→ HTTP 400)
     */
    public static Parsed parse(String deviceLink) {
        if (deviceLink == null || deviceLink.isBlank()) {
            throw new IllegalArgumentException("Invalid parameter 'deviceLink': must not be empty");
        }
        if (!isAbsoluteUrl(deviceLink)) {
            throw new IllegalArgumentException("Invalid parameter 'deviceLink': not a valid URL");
        }

        String flowType = extractQueryParam(deviceLink, "deviceLinkType");
        if (!FLOW_QR.equals(flowType) && !isSameDevice(flowType)) {
            throw invalidLink("'deviceLinkType' must be one of QR, Web2App, App2App");
        }

        String elapsedSeconds = extractQueryParam(deviceLink, "elapsedSeconds");
        if (FLOW_QR.equals(flowType)) {
            if (elapsedSeconds == null || elapsedSeconds.isBlank()) {
                throw invalidLink("'elapsedSeconds' is mandatory for the QR flow");
            }
            if (!elapsedSeconds.matches("\\d+")) {
                throw invalidLink("'elapsedSeconds' must be a non-negative integer");
            }
        } else if (elapsedSeconds != null) {
            throw invalidLink("'elapsedSeconds' is not allowed for the " + flowType + " flow");
        }

        String sessionToken = requireLinkParam(deviceLink, "sessionToken");
        String sessionType = requireLinkParam(deviceLink, "sessionType");
        if (!SESSION_TYPES.contains(sessionType)) {
            throw invalidLink("'sessionType' must be one of auth, sign, cert");
        }
        requireLinkParam(deviceLink, "version");
        requireLinkParam(deviceLink, "lang");
        requireLinkParam(deviceLink, "authCode");
        return new Parsed(flowType, sessionToken, sessionType);
    }

    private static boolean isAbsoluteUrl(String value) {
        try {
            return URI.create(value).isAbsolute();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String requireLinkParam(String deviceLink, String name) {
        String value = extractQueryParam(deviceLink, name);
        if (value == null || value.isBlank()) {
            throw invalidLink("'" + name + "' is mandatory");
        }
        return value;
    }

    private static IllegalArgumentException invalidLink(String problem) {
        return new IllegalArgumentException("Invalid parameter 'deviceLink': device link query parameter " + problem);
    }

    /**
     * The final same-device callback URL: the RP's callback URL with {@code userChallengeVerifier} and
     * {@code sessionSecretDigest} appended as query parameters.
     */
    public static String callbackUrl(String baseCallbackUrl, String userChallengeVerifier, String sessionSecretDigest) {
        String separator = baseCallbackUrl.contains("?") ? "&" : "?";
        return baseCallbackUrl + separator
                + "userChallengeVerifier=" + encode(userChallengeVerifier)
                + "&sessionSecretDigest=" + encode(sessionSecretDigest);
    }

    private static String encode(String value) {
        return value == null ? "" : URLEncoder.encode(value, StandardCharsets.UTF_8);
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
