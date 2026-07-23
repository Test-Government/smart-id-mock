package ee.testgov.smartidmock

import ee.testgov.smartidmock.pki.TestCertificateProvider

import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec

/** End-to-end: ACSP_V2 signature from the full HTTP flow verifies against the returned cert with the client's PSS recipe. */
class AcspFlowValidationSpec extends MockSpec {

    static final String SCHEME = "smart-id-demo"
    static final String RP_NAME = "DEMO"

    def "ACSP signature from the full flow validates like the official client"() {
        given:
        startMock(certs: new TestCertificateProvider())
        def rpChallenge = Base64.encoder.encodeToString("rp-challenge".bytes)
        def interactions = Base64.encoder.encodeToString('[{"type":"displayTextAndPIN","displayText60":"Log in?"}]'.bytes)
        def body = """{"relyingPartyName":"${RP_NAME}","signatureProtocol":"ACSP_V2",""" +
                """"signatureProtocolParameters":{"rpChallenge":"${rpChallenge}"},"interactions":"${interactions}"}"""

        when:
        def sessionId = postJson("${V3}/authentication/notification/document/PNOEE-40404040009-MOCK-Q", body).jsonPath().getString("sessionID")
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath()

        then:
        def serverRandom = status.getString("signature.serverRandom")
        def interactionTypeUsed = status.getString("interactionTypeUsed")
        def interactionsDigest = Base64.encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(interactions.bytes))
        def userChallenge = status.getString("signature.userChallenge")
        userChallenge   // notification auth must carry a non-empty userChallenge
        def payload = [SCHEME, "ACSP_V2", serverRandom, rpChallenge, userChallenge,
                       Base64.encoder.encodeToString(RP_NAME.bytes), "",
                       interactionsDigest, interactionTypeUsed, "", "Notification"].join("|")
        verify(status.getString("cert.value"), payload.bytes, status.getString("signature.value"))
    }

    private static boolean verify(String certBase64, byte[] payload, String signatureValue) {
        def cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(Base64.decoder.decode(certBase64)))
        def verifier = Signature.getInstance("RSASSA-PSS")
        verifier.setParameter(new PSSParameterSpec("SHA-512", "MGF1", MGF1ParameterSpec.SHA512, 64, 1))
        verifier.initVerify(cert.publicKey)
        verifier.update(payload)
        verifier.verify(Base64.decoder.decode(signatureValue))
    }
}
