package ee.testgov.smartidmock.signature

import spock.lang.Specification

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.Signature
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec

class SignerSpec extends Specification {

    def signer = new Signer()

    def "ACSP signature validates under the client's PSS verification recipe"() {
        given:
        KeyPair keyPair = rsa()
        byte[] payload = AcspV2Payload.build("smart-id-demo", signer.newServerRandom(), "rp-challenge", "",
                "DEMO", "", AcspV2Payload.interactionsDigest("aW50ZXJhY3Rpb25z"),
                "displayTextAndPIN", "", "Notification")

        when:
        String value = signer.signToBase64(keyPair.private, payload)

        then:
        verify(keyPair.public, payload, value)
    }

    def "signature does not validate for a different payload"() {
        given:
        KeyPair keyPair = rsa()
        String value = signer.signToBase64(keyPair.private, "payload-a".bytes)

        expect:
        !verify(keyPair.public, "payload-b".bytes, value)
    }

    private static KeyPair rsa() {
        def generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048)
        generator.generateKeyPair()
    }

    private static boolean verify(PublicKey publicKey, byte[] payload, String base64Signature) {
        def verifier = Signature.getInstance("RSASSA-PSS")
        verifier.setParameter(new PSSParameterSpec("SHA-512", "MGF1", MGF1ParameterSpec.SHA512, 64, 1))
        verifier.initVerify(publicKey)
        verifier.update(payload)
        verifier.verify(Base64.decoder.decode(base64Signature))
    }
}
