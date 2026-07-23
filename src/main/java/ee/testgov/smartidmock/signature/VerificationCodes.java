package ee.testgov.smartidmock.signature;

import ee.testgov.smartidmock.dto.VerificationCode;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * Computes the numeric verification code for signature flows: the last two bytes of
 * {@code SHA-256(digest)} as an integer, modulo 10000, zero-padded to four digits.
 */
public final class VerificationCodes {

    // Confirmed against the client's VerificationCodeType.NUMERIC4.
    private static final String TYPE = "numeric4";

    private VerificationCodes() {
    }

    public static VerificationCode fromDigestBase64(String digestBase64) {
        if (digestBase64 == null || digestBase64.isBlank()) {
            return new VerificationCode(TYPE, "0000");
        }
        try {
            byte[] digest = Base64.getDecoder().decode(digestBase64);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(digest);
            int code = (((hash[hash.length - 2] & 0xFF) << 8) | (hash[hash.length - 1] & 0xFF)) % 10000;
            return new VerificationCode(TYPE, String.format("%04d", code));
        } catch (IllegalArgumentException | NoSuchAlgorithmException e) {
            return new VerificationCode(TYPE, "0000");
        }
    }
}
