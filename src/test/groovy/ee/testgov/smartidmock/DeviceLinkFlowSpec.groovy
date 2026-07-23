package ee.testgov.smartidmock

import ee.testgov.smartidmock.devicelink.DeviceLink
import ee.testgov.smartidmock.pki.TestCertificateProvider
import io.javalin.Javalin

import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class DeviceLinkFlowSpec extends MockSpec {

    static final String SCHEME = "smart-id-demo"
    static final String RP_NAME = "DEMO"
    static final String DOC = "PNOEE-40404040009-MOCK-Q"

    def setup() {
        startMock(certs: new TestCertificateProvider())
    }

    def "init returns a well-formed token/secret/base and stays pending until triggered"() {
        when:
        def init = postJson("${V3}/authentication/device-link/document/${DOC}", "{}").jsonPath()

        then:
        init.getString("sessionToken") ==~ /[A-Za-z0-9]{24}/
        init.getString("sessionSecret") ==~ /[A-Za-z0-9+\/]{24}/
        init.getString("deviceLinkBase") == "http://localhost:8080/device-link"   // the mock, not smart-id.com
        !init.getString("deviceLinkBase").contains("smart-id.com")
        http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=0").jsonPath().getString("state") == "RUNNING"
    }

    def "QR trigger completes and the ACSP signature validates like the official client"() {
        given:
        def rpChallenge = Base64.encoder.encodeToString("rp-challenge".bytes)
        def interactions = Base64.encoder.encodeToString('[{"type":"displayTextAndPIN","displayText60":"Log in?"}]'.bytes)
        def initBody = """{"relyingPartyName":"${RP_NAME}","signatureProtocol":"ACSP_V2",""" +
                """"signatureProtocolParameters":{"rpChallenge":"${rpChallenge}"},"interactions":"${interactions}"}"""
        def init = postJson("${V3}/authentication/device-link/document/${DOC}", initBody).jsonPath()
        def sessionId = init.getString("sessionID")
        def token = init.getString("sessionToken")

        when:
        def deviceLink = "https://smart-id.com/device-link?deviceLinkType=QR&sessionToken=${token}&authCode=ignored"
        def triggerCode = postJson("/mock/device-link", """{"deviceLink":"${deviceLink}","flowType":"QR"}""").statusCode()

        then:
        triggerCode == 200
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath()
        status.getString("state") == "COMPLETE"
        status.getString("signatureProtocol") == "ACSP_V2"
        status.getString("signature.flowType") == "QR"

        and: "the QR ACSP payload verifies against the returned certificate"
        def interactionsDigest = Base64.encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(interactions.bytes))
        def userChallenge = status.getString("signature.userChallenge")
        userChallenge   // QR carries a non-empty userChallenge (SK returns it; client rejects empty)
        def payload = [SCHEME, "ACSP_V2", status.getString("signature.serverRandom"), rpChallenge, userChallenge,
                       Base64.encoder.encodeToString(RP_NAME.bytes), "",
                       interactionsDigest, status.getString("interactionTypeUsed"), "", "QR"].join("|")
        verify(status.getString("cert.value"), payload.bytes, status.getString("signature.value"))
    }

    def "same-device flow fires the callback with matching digests"() {
        given:
        def latch = new CountDownLatch(1)
        def verifier = new AtomicReference<String>()
        def secretDigest = new AtomicReference<String>()
        Javalin stub = Javalin.create {
            it.startup.showJavalinBanner = false
            it.routes.get("/callback") { ctx ->
                verifier.set(ctx.queryParam("userChallengeVerifier"))
                secretDigest.set(ctx.queryParam("sessionSecretDigest"))
                latch.countDown()
                ctx.result("ok")
            }
        }.start(0)
        def callbackUrl = "http://localhost:${stub.port()}/callback?value=np+testCorrelation"

        def initBody = """{"relyingPartyName":"${RP_NAME}","signatureProtocol":"ACSP_V2",""" +
                """"signatureProtocolParameters":{"rpChallenge":"YQ=="},"initialCallbackUrl":"${callbackUrl}"}"""
        def init = postJson("${V3}/authentication/device-link/document/${DOC}", initBody).jsonPath()
        def token = init.getString("sessionToken")
        def sessionSecret = init.getString("sessionSecret")
        def sessionId = init.getString("sessionID")

        when:
        def deviceLink = "https://smart-id.com/device-link?deviceLinkType=Web2App&sessionToken=${token}"
        def trigger = postJson("/mock/device-link", """{"deviceLink":"${deviceLink}","flowType":"Web2App"}""").jsonPath()

        then:
        latch.await(5, TimeUnit.SECONDS)
        secretDigest.get() == DeviceLink.sessionSecretDigest(sessionSecret)

        and: "the trigger response carries what the RP needs to continue the SK 3.1.7 callback flow"
        trigger.getString("sessionID") == sessionId
        trigger.getString("value") == "np+testCorrelation"   // literal '+' preserved, not decoded to a space
        trigger.getString("sessionSecret") == sessionSecret
        trigger.getString("sessionSecretDigest") == DeviceLink.sessionSecretDigest(sessionSecret)
        trigger.getString("sessionSecretDigest") == secretDigest.get()
        trigger.getString("userChallengeVerifier") == verifier.get()

        and: "the sessionID drives the follow-up poll, whose userChallenge verifies the returned verifier"
        def status = http().get("${V3}/session/${trigger.getString('sessionID')}?timeoutMs=5000").jsonPath()
        status.getString("signature.userChallenge") == DeviceLink.userChallenge(trigger.getString("userChallengeVerifier"))
        status.getString("signature.flowType") == "Web2App"

        cleanup:
        stub.stop()
    }

    def "anonymous certificate choice resolves the identity from the trigger"() {
        given:
        def init = postJson("${V3}/signature/certificate-choice/device-link/anonymous", "{}").jsonPath()
        def token = init.getString("sessionToken")
        def sessionId = init.getString("sessionID")

        when:
        def deviceLink = "https://smart-id.com/device-link?sessionToken=${token}"
        postJson("/mock/device-link", """{"deviceLink":"${deviceLink}","flowType":"QR","documentNumber":"${DOC}"}""")

        then:
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath()
        status.getString("result.endResult") == "OK"
        status.getString("result.documentNumber") == DOC
        status.getString("cert.value")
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
