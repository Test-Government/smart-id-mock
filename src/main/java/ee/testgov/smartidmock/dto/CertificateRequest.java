package ee.testgov.smartidmock.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Body of a certificate-choice / certificate-by-document request (unknown fields ignored). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CertificateRequest(String relyingPartyUUID, String relyingPartyName, String certificateLevel) {

    public static CertificateRequest empty() {
        return new CertificateRequest(null, null, null);
    }
}
