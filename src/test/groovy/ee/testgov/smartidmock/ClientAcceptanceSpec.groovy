package ee.testgov.smartidmock

import ee.sk.smartid.HashAlgorithm
import ee.sk.smartid.signature.MaskGenAlgorithm
import ee.sk.smartid.signature.RsaSsaPssParameters
import ee.sk.smartid.signature.RsaSsaPssSignatureFactory
import ee.sk.smartid.signature.SignatureValueValidatorImpl
import ee.sk.smartid.signature.TrailerField
import ee.testgov.smartidmock.pki.TestCertificateProvider

import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * Acceptance: the mock's auth signature is accepted by SK's own v3 client classes
 * ({@link SignatureValueValidatorImpl} + {@link RsaSsaPssSignatureFactory}), configured from the
 * PSS parameters the mock advertises.
 */
class ClientAcceptanceSpec extends MockSpec {

    static final String SCHEME = "smart-id-demo"
    static final String RP_NAME = "DEMO"

    def "mock authentication signature is accepted by SK's client validator (and rejects tampering)"() {
        given:
        startMock(certs: new TestCertificateProvider())
        def rpChallenge = Base64.encoder.encodeToString("rp-challenge".bytes)
        def interactions = Base64.encoder.encodeToString('[{"type":"displayTextAndPIN","displayText60":"Log in?"}]'.bytes)
        def body = """{"relyingPartyName":"${RP_NAME}","signatureProtocol":"ACSP_V2",""" +
                """"signatureProtocolParameters":{"rpChallenge":"${rpChallenge}"},"interactions":"${interactions}"}"""

        def sessionId = postJson("${V3}/authentication/notification/document/PNOEE-40404040009-MOCK-Q", body).jsonPath().getString("sessionID")
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath()

        def interactionsDigest = Base64.encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(interactions.bytes))
        byte[] payload = ([SCHEME, "ACSP_V2", status.getString("signature.serverRandom"), rpChallenge,
                           status.getString("signature.userChallenge"),
                           Base64.encoder.encodeToString(RP_NAME.bytes), "", interactionsDigest,
                           status.getString("interactionTypeUsed"), "", "Notification"].join("|")).bytes
        def cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(Base64.decoder.decode(status.getString("cert.value"))))
        byte[] signatureValue = Base64.decoder.decode(status.getString("signature.value"))

        // Configure SK's PSS factory from the parameters the mock advertised.
        def params = new RsaSsaPssParameters()
        params.digestHashAlgorithm = HashAlgorithm.fromString(status.getString("signature.signatureAlgorithmParameters.hashAlgorithm")).get()
        params.maskGenAlgorithm = MaskGenAlgorithm.ID_MGF1
        params.maskHashAlgorithm = HashAlgorithm.fromString(status.getString("signature.signatureAlgorithmParameters.maskGenAlgorithm.parameters.hashAlgorithm")).get()
        params.saltLength = status.getInt("signature.signatureAlgorithmParameters.saltLength")
        params.trailerField = TrailerField.fromString(status.getString("signature.signatureAlgorithmParameters.trailerField"))
        def validator = new SignatureValueValidatorImpl()

        when: "verified with SK's own validator"
        validator.validate(signatureValue, payload, cert, new RsaSsaPssSignatureFactory(params))

        then:
        notThrown(RuntimeException)

        when: "the payload is tampered"
        validator.validate(signatureValue, "tampered".bytes, cert, new RsaSsaPssSignatureFactory(params))

        then:
        thrown(RuntimeException)
    }
}
