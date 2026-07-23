package ee.testgov.smartidmock.signature;

import ee.testgov.smartidmock.dto.SessionSignature;
import org.bouncycastle.jce.provider.BouncyCastleProvider;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Security;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.Base64;

/**
 * Produces RP API v3 RSASSA-PSS signatures matching SK's client verification: hash SHA-512,
 * MGF1-SHA-512, salt length 64, trailer field {@code 0xbc} (PSS value {@code 1}), algorithm name
 * {@code rsassa-pss}. Signs via BouncyCastle; the same PSS parameters are echoed in the session status.
 */
public final class Signer {

    static final String HASH_ALGORITHM = "SHA-512";
    static final String MASK_GEN_ALGORITHM = "id-mgf1";
    static final int SALT_LENGTH = 64;
    static final String TRAILER_FIELD = "0xbc";
    static final int TRAILER_FIELD_PSS = 1;
    static final String SIGNATURE_ALGORITHM_NAME = "rsassa-pss";

    static {
        if (Security.getProvider("BC") == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    private final SecureRandom random = new SecureRandom();

    /** Signs {@code message} with RSASSA-PSS and returns the Base64-encoded signature value. */
    public String signToBase64(PrivateKey privateKey, byte[] message) {
        try {
            Signature signature = Signature.getInstance("RSASSA-PSS", "BC");
            signature.setParameter(new PSSParameterSpec(
                    HASH_ALGORITHM, "MGF1", new MGF1ParameterSpec(HASH_ALGORITHM), SALT_LENGTH, TRAILER_FIELD_PSS));
            signature.initSign(privateKey);
            signature.update(message);
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to produce RSASSA-PSS signature", e);
        }
    }

    /** The signature algorithm name reported in the session status ({@code rsassa-pss}). */
    public static String signatureAlgorithmName() {
        return SIGNATURE_ALGORITHM_NAME;
    }

    /** A fresh Base64 server random (32 bytes) for the ACSP payload. */
    public String newServerRandom() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    /** The PSS parameters block echoed in the session status, matching {@link #signToBase64}. */
    public static SessionSignature.SignatureAlgorithmParameters pssParameters() {
        return new SessionSignature.SignatureAlgorithmParameters(
                HASH_ALGORITHM,
                new SessionSignature.MaskGenAlgorithm(MASK_GEN_ALGORITHM,
                        new SessionSignature.MaskGenAlgorithmParameters(HASH_ALGORITHM)),
                SALT_LENGTH,
                TRAILER_FIELD);
    }

    public static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
