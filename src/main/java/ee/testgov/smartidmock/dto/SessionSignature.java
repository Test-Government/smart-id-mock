package ee.testgov.smartidmock.dto;

/**
 * The {@code signature} object of a completed session status (RP API v3). {@code value} is an
 * RSASSA-PSS signature (over the ACSP payload for auth, over the digest for signing);
 * {@code signatureAlgorithmParameters} carries the PSS params used to verify it.
 */
public record SessionSignature(
        String value,
        String serverRandom,
        String userChallenge,
        String flowType,
        String signatureAlgorithm,
        SignatureAlgorithmParameters signatureAlgorithmParameters) {

    public record SignatureAlgorithmParameters(
            String hashAlgorithm,
            MaskGenAlgorithm maskGenAlgorithm,
            Integer saltLength,
            String trailerField) {
    }

    public record MaskGenAlgorithm(String algorithm, MaskGenAlgorithmParameters parameters) {
    }

    public record MaskGenAlgorithmParameters(String hashAlgorithm) {
    }
}
