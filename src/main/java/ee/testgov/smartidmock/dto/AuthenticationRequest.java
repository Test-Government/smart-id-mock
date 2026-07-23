package ee.testgov.smartidmock.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Set;

/** Parsed body of a notification/device-link authentication init request (unknown fields ignored). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AuthenticationRequest(
        String relyingPartyUUID,
        String relyingPartyName,
        String certificateLevel,
        String signatureProtocol,
        AcspParameters signatureProtocolParameters,
        String interactions,
        Set<String> capabilities,
        String nonce,
        String initialCallbackUrl) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AcspParameters(String rpChallenge, String signatureAlgorithm, HashParameters signatureAlgorithmParameters) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record HashParameters(String hashAlgorithm) {
    }

    public static AuthenticationRequest empty() {
        return new AuthenticationRequest(null, null, null, null, null, null, null, null, null);
    }

    public String rpChallenge() {
        return signatureProtocolParameters == null ? null : signatureProtocolParameters.rpChallenge();
    }
}
