package ee.testgov.smartidmock.signature;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * Builds the ACSP_V2 authentication payload: the fields joined by {@code |} as UTF-8, byte-for-byte
 * what SK's client reconstructs. RP name and optional brokered name are Base64-encoded, interactions
 * is digested. For notification flows {@code userChallenge}/{@code callbackUrl} are empty and
 * {@code flowTypeDescription} is {@code "Notification"}.
 */
public final class AcspV2Payload {

    public static final String PROTOCOL = "ACSP_V2";

    private AcspV2Payload() {
    }

    public static byte[] build(String schemaName,
                               String serverRandom,
                               String rpChallenge,
                               String userChallenge,
                               String relyingPartyName,
                               String brokeredRpName,
                               String interactionsDigest,
                               String interactionTypeUsed,
                               String callbackUrl,
                               String flowTypeDescription) {
        String[] parts = {
                schemaName,
                PROTOCOL,
                serverRandom,
                rpChallenge,
                orEmpty(userChallenge),
                toBase64(relyingPartyName),
                isEmpty(brokeredRpName) ? "" : toBase64(brokeredRpName),
                interactionsDigest,
                interactionTypeUsed,
                orEmpty(callbackUrl),
                flowTypeDescription
        };
        return String.join("|", parts).getBytes(StandardCharsets.UTF_8);
    }

    /** Base64(SHA-256(interactions)), where {@code interactions} is the request's Base64 string. */
    public static String interactionsDigest(String interactions) {
        byte[] digest = sha256(orEmpty(interactions).getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(digest);
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String toBase64(String value) {
        return Base64.getEncoder().encodeToString(orEmpty(value).getBytes(StandardCharsets.UTF_8));
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }
}
