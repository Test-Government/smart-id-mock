package ee.testgov.smartidmock.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.javalin.openapi.OpenApiName;

import java.util.Set;

/** Parsed body of a notification/device-link signature init request (unknown fields ignored). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SignatureRequest(
        String relyingPartyUUID,
        String relyingPartyName,
        String certificateLevel,
        String signatureProtocol,
        RawDigestParameters signatureProtocolParameters,
        String nonce,
        Set<String> capabilities,
        String interactions,
        String initialCallbackUrl,
        // Mandatory for the linked notification-signature flow: id of the prior certificate-choice session.
        String linkedSessionID) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RawDigestParameters(String digest, String signatureAlgorithm, HashParameters signatureAlgorithmParameters) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @OpenApiName("SignatureHashParameters")
    public record HashParameters(String hashAlgorithm) {
    }

    public static SignatureRequest empty() {
        return new SignatureRequest(null, null, null, null, null, null, null, null, null, null);
    }

    public String digest() {
        return signatureProtocolParameters == null ? null : signatureProtocolParameters.digest();
    }
}
