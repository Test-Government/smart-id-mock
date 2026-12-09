package ee.testgov.smartidmock

import ee.testgov.smartidmock.devicelink.DeviceLink
import ee.testgov.smartidmock.pki.CertificateProvider
import ee.testgov.smartidmock.pki.TestCertificateProvider
import groovy.json.JsonOutput
import io.javalin.Javalin

import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DeviceLinkFlowSpec extends MockSpec {

    static final String SCHEME = "smart-id-demo"
    static final String RP_NAME = "DEMO"
    static final String DOC = "PNOEE-40404040009-MOCK-Q"
    static final String REFUSING_DOC = "PNOEE-30403039917-MOCK-Q"
    /** The device-link query parameters that follow the session token. */
    static final String TAIL = "sessionType=auth&version=1.0&lang=eng&authCode=x"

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
        def triggerCode = sendTrigger(link('QR', token)).statusCode()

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
        def trigger = sendTrigger(link('Web2App', token)).jsonPath()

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
        sendTrigger(link('QR', token, 'cert'))

        then:
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath()
        status.getString("result.endResult") == "OK"
        status.getString("result.documentNumber") == DOC
        status.getString("cert.value")
    }

    def "disableCallbackGetRequest withholds the callback and serves it from the callback-url endpoint"() {
        given:
        def stub = new CallbackStub()
        def init = initWithCallback(DOC, stub.url("/callback?value=abc"))
        def token = init.getString("sessionToken")
        def sessionSecret = init.getString("sessionSecret")

        when:
        def trigger = sendTrigger(link('App2App', token), [browserCookie: "a=b;c=d", disableCallbackGetRequest: true]).jsonPath()
        def response = http().get("/mock/device-link/callback-url/${token}")

        then: "the endpoint returns the final URL and the submitted cookie"
        response.statusCode() == 200
        def callbackUrl = response.jsonPath().getString("callbackUrl")
        callbackUrl.startsWith(stub.url("/callback?value=abc&"))
        DeviceLink.extractQueryParam(callbackUrl, "userChallengeVerifier") == trigger.getString("userChallengeVerifier")
        DeviceLink.extractQueryParam(callbackUrl, "sessionSecretDigest") == DeviceLink.sessionSecretDigest(sessionSecret)
        response.jsonPath().getString("browserCookie") == "a=b;c=d"
        trigger.getString("callbackUrl") == callbackUrl

        and: "the mock did not call the RP itself"
        !stub.awaitCall(500)

        cleanup:
        stub.stop()
    }

    def "re-triggering a session discards the callback withheld by the earlier trigger"() {
        given:
        def stub = new CallbackStub()
        def init = initWithCallback(DOC, stub.url("/callback"))
        def token = init.getString("sessionToken")
        sendTrigger(link('Web2App', token), [disableCallbackGetRequest: true])

        when:
        def retrigger = sendTrigger(link('Web2App', token)).jsonPath()

        then: "the second trigger fires its own callback, and the stale one is no longer served"
        stub.awaitCall(5000)
        stub.verifier.get() == retrigger.getString("userChallengeVerifier")
        http().get("/mock/device-link/callback-url/${token}").statusCode() == 404

        and: "the session's signature matches the second trigger's verifier"
        def status = http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=5000").jsonPath()
        status.getString("signature.userChallenge") == DeviceLink.userChallenge(retrigger.getString("userChallengeVerifier"))

        cleanup:
        stub.stop()
    }

    def "callback-url long-polls until the trigger arrives"() {
        given:
        def init = initWithCallback(DOC, "http://localhost:1/callback")
        def token = init.getString("sessionToken")
        def poll = Thread.start { http().get("/mock/device-link/callback-url/${token}?timeoutMs=10000") }

        when:
        Thread.sleep(500)
        sendTrigger(link('Web2App', token), [disableCallbackGetRequest: true])
        poll.join(10_000)

        then:
        !poll.isAlive()
        http().get("/mock/device-link/callback-url/${token}?timeoutMs=0").statusCode() == 200
    }

    def "replacementInitialCallbackUrl overrides the callback target but not the signed payload"() {
        given:
        def original = "https://rp.example.com/callback?value=xyz"
        def stub = new CallbackStub()
        def interactions = Base64.encoder.encodeToString('[{"type":"displayTextAndPIN","displayText60":"Log in?"}]'.bytes)
        def init = initWithCallback(DOC, original, interactions)
        def token = init.getString("sessionToken")

        when:
        def trigger = sendTrigger(link('Web2App', token), [replacementInitialCallbackUrl: stub.url('/replaced')]).jsonPath()

        then: "the mock calls the replacement URL"
        stub.awaitCall(5000)
        stub.path.get() == "/replaced"
        stub.verifier.get() == trigger.getString("userChallengeVerifier")

        and: "the ACSP payload still carries the initialCallbackUrl the RP sent at init"
        def status = http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=5000").jsonPath()
        def interactionsDigest = Base64.encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(interactions.bytes))
        def payload = [SCHEME, "ACSP_V2", status.getString("signature.serverRandom"), "YQ==",
                       status.getString("signature.userChallenge"), Base64.encoder.encodeToString(RP_NAME.bytes), "",
                       interactionsDigest, status.getString("interactionTypeUsed"), original, "Web2App"].join("|")
        verify(status.getString("cert.value"), payload.bytes, status.getString("signature.value"))

        cleanup:
        stub.stop()
    }

    def "callback-url is 404 unless the flow was same-device, OK and had the callback disabled (#scenario)"() {
        given:
        def stub = new CallbackStub()
        def token = initWithCallback(doc, stub.url("/callback")).getString("sessionToken")
        sendTrigger(link(type, token), [documentNumber: doc, disableCallbackGetRequest: disabled])

        expect:
        def response = http().get("/mock/device-link/callback-url/${token}?timeoutMs=300")
        response.statusCode() == 404
        response.jsonPath().getString("message") == "Did not find a callback URL for the provided session token"

        and: "the mock fires the GET only for the successful same-device flow"
        stub.awaitCall(300) == fired

        cleanup:
        stub.stop()

        where:
        scenario                | doc                        | type      | disabled || fired
        "QR flow"               | DOC                        | "QR"      | true     || false
        "QR flow, not disabled" | DOC                        | "QR"      | false    || false
        "non-OK result"         | REFUSING_DOC               | "Web2App" | false    || false
        "non-OK, disabled"      | REFUSING_DOC               | "Web2App" | true     || false
        "callback not disabled" | DOC                        | "Web2App" | false    || true
    }

    def "callback-url is 404 for an unknown session token"() {
        expect:
        http().get("/mock/device-link/callback-url/unknownToken000000000000").statusCode() == 404
    }

    def "callback-url rejects an out-of-range or non-numeric timeoutMs (#timeoutMs)"() {
        expect:
        http().get("/mock/device-link/callback-url/anyToken?timeoutMs=${timeoutMs}").statusCode() == 400

        where:
        timeoutMs << ["30001", "-1", "abc"]
    }

    def "trigger rejects a device link that does not have the documented structure (#problem)"() {
        given:
        def init = postJson("${V3}/authentication/device-link/document/${DOC}", "{}").jsonPath()
        def token = init.getString("sessionToken")

        when:
        def response = sendTrigger("https://smart-id.com/device-link?${query}".replace("TOKEN", token))

        then:
        response.statusCode() == 400
        response.jsonPath().getString("message") == "Invalid parameter 'deviceLink': device link query parameter ${problem}"

        and: "the rejected trigger left the session pending"
        http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=0").jsonPath().getString("state") == "RUNNING"

        where:
        query                                                                                    || problem
        "sessionToken=TOKEN&${TAIL}"                                                             || "'deviceLinkType' must be one of QR, Web2App, App2App"
        "deviceLinkType=Bogus&sessionToken=TOKEN&${TAIL}"                                        || "'deviceLinkType' must be one of QR, Web2App, App2App"
        "deviceLinkType=QR&sessionToken=TOKEN&${TAIL}"                                           || "'elapsedSeconds' is mandatory for the QR flow"
        "deviceLinkType=QR&elapsedSeconds=x&sessionToken=TOKEN&${TAIL}"                          || "'elapsedSeconds' must be a non-negative integer"
        "deviceLinkType=Web2App&elapsedSeconds=1&sessionToken=TOKEN&${TAIL}"                     || "'elapsedSeconds' is not allowed for the Web2App flow"
        "deviceLinkType=Web2App&${TAIL}"                                                         || "'sessionToken' is mandatory"
        "deviceLinkType=Web2App&sessionToken=TOKEN&version=1.0&lang=eng&authCode=x"              || "'sessionType' is mandatory"
        "deviceLinkType=Web2App&sessionToken=TOKEN&sessionType=bogus&version=1.0&lang=eng&authCode=x" || "'sessionType' must be one of auth, sign, cert"
        "deviceLinkType=Web2App&sessionToken=TOKEN&sessionType=sign&version=1.0&lang=eng&authCode=x"  || "'sessionType' does not match the session"
        "deviceLinkType=Web2App&sessionToken=TOKEN&sessionType=auth&lang=eng&authCode=x"         || "'version' is mandatory"
        "deviceLinkType=Web2App&sessionToken=TOKEN&sessionType=auth&version=1.0&authCode=x"      || "'lang' is mandatory"
        "deviceLinkType=Web2App&sessionToken=TOKEN&sessionType=auth&version=1.0&lang=eng"        || "'authCode' is mandatory"
    }

    def "trigger rejects a request body SK would reject (#scenario)"() {
        given:
        def init = initWithCallback(DOC, "https://rp.example.com/callback")
        def body = [documentNumber: DOC, deviceLink: link(type, init.getString("sessionToken")), browserCookie: "a=b"] + change

        when:
        def response = postJson("/mock/device-link", JsonOutput.toJson(body.findAll { it.value != null }))

        then:
        response.statusCode() == 400
        response.jsonPath().getString("message").startsWith("Invalid parameter '${parameter}'")

        and: "the rejected trigger left the session pending"
        http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=0").jsonPath().getString("state") == "RUNNING"

        where:
        scenario                       | type      | change                                                    || parameter
        "no documentNumber"            | "QR"      | [documentNumber: null]                                    || "documentNumber"
        "blank documentNumber"         | "Web2App" | [documentNumber: " "]                                     || "documentNumber"
        "Web2App without a cookie"     | "Web2App" | [browserCookie: null]                                     || "browserCookie"
        "App2App without a cookie"     | "App2App" | [browserCookie: null]                                     || "browserCookie"
        "cookie with a line break"     | "Web2App" | [browserCookie: "a=b\r\nX-Injected: 1"]                   || "browserCookie"
        "cookie beyond Latin-1"        | "Web2App" | [browserCookie: "name=\u20ac"]                            || "browserCookie"
        "host the mock cannot call"    | "Web2App" | [replacementInitialCallbackUrl: "http://rp_app:8080/cb"]  || "replacementInitialCallbackUrl"
        "removed initialCallbackUrl"   | "Web2App" | [initialCallbackUrl: "http://rp.example.com/cb"]          || "initialCallbackUrl"
        "replacement URL with a space" | "Web2App" | [replacementInitialCallbackUrl: "https://rp.example/c b"] || "replacementInitialCallbackUrl"
        "replacement URL not http(s)"  | "Web2App" | [replacementInitialCallbackUrl: "myapp://callback"]       || "replacementInitialCallbackUrl"
    }

    def "QR trigger does not need a browserCookie"() {
        given:
        def token = postJson("${V3}/authentication/device-link/document/${DOC}", "{}").jsonPath().getString("sessionToken")

        expect:
        postJson("/mock/device-link", JsonOutput.toJson([documentNumber: DOC, deviceLink: link('QR', token)])).statusCode() == 200
    }

    def "anonymous trigger without a documentNumber is a 400, not a server error"() {
        given:
        def token = postJson("${V3}/authentication/device-link/anonymous", "{}").jsonPath().getString("sessionToken")

        expect:
        postJson("/mock/device-link", JsonOutput.toJson([deviceLink: link('QR', token)])).statusCode() == 400
    }

    def "re-triggering an anonymous session with another account replaces the earlier result entirely"() {
        given:
        def init = postJson("${V3}/authentication/device-link/anonymous", "{}").jsonPath()
        def token = init.getString("sessionToken")
        def statusUrl = "${V3}/session/${init.getString('sessionID')}?timeoutMs=5000"

        when: "first an account that succeeds"
        sendTrigger(link('QR', token))
        def first = http().get(statusUrl).jsonPath()

        and: "then one that does not"
        sendTrigger(link('QR', token), [documentNumber: REFUSING_DOC])
        def second = http().get(statusUrl).jsonPath()

        then:
        first.getString("result.endResult") == "OK"
        first.getString("cert.value")

        and: "the second trigger's account decides, and nothing of the first result is left behind"
        second.getString("result.endResult") != "OK"
        second.getString("result.documentNumber") == REFUSING_DOC
        second.get("cert") == null
        second.get("signature") == null
        second.get("signatureProtocol") == null
    }

    def "a session started for a document number keeps it whatever the trigger body says"() {
        given:
        def init = postJson("${V3}/authentication/device-link/document/${DOC}", "{}").jsonPath()

        when:
        sendTrigger(link('QR', init.getString("sessionToken")), [documentNumber: REFUSING_DOC])

        then:
        def status = http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=5000").jsonPath()
        status.getString("result.endResult") == "OK"
        status.getString("result.documentNumber") == DOC
    }

    def "a replacement URL the mock cannot call is fine when the RP makes the call itself"() {
        given:
        def token = initWithCallback(DOC, "https://rp.example.com/callback").getString("sessionToken")

        when:
        def response = sendTrigger(link('Web2App', token),
                [replacementInitialCallbackUrl: "http://rp_app:8080/cb", disableCallbackGetRequest: true])

        then:
        response.statusCode() == 200
        http().get("/mock/device-link/callback-url/${token}").jsonPath().getString("callbackUrl")
                .startsWith("http://rp_app:8080/cb?userChallengeVerifier=")
    }

    def "a re-trigger that fails part-way leaves the earlier result in place"() {
        given: "a certificate source that fails on demand"
        def failing = new AtomicBoolean()
        def delegate = new TestCertificateProvider()
        app.stop()
        startMock(certs: { identity, type, name ->
            if (failing.get()) {
                throw new IllegalStateException("PKI unreachable")
            }
            delegate.forIdentity(identity, type, name)
        } as CertificateProvider)
        def init = initWithCallback(DOC, "https://rp.example.com/callback")
        def token = init.getString("sessionToken")
        def statusUrl = "${V3}/session/${init.getString('sessionID')}?timeoutMs=5000"
        sendTrigger(link('Web2App', token), [disableCallbackGetRequest: true])
        def before = http().get(statusUrl).jsonPath()

        when:
        failing.set(true)
        def retrigger = sendTrigger(link('Web2App', token), [disableCallbackGetRequest: true])

        then: "the failed trigger changed nothing"
        retrigger.statusCode() == 500
        def after = http().get(statusUrl).jsonPath()
        after.getString("state") == "COMPLETE"
        after.getString("result.endResult") == "OK"
        after.getString("signature.value") == before.getString("signature.value")
        http().get("/mock/device-link/callback-url/${token}").statusCode() == 200
    }

    def "an unusable initialCallbackUrl does not fail the trigger"() {
        given:
        def init = initWithCallback(DOC, "myapp://callback")

        when:
        def response = sendTrigger(link('App2App', init.getString("sessionToken")))

        then:
        response.statusCode() == 200
        http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=5000").jsonPath().getString("result.endResult") == "OK"
    }

    def "a completion delay keeps a triggered session RUNNING and holds the callback back"() {
        given:
        restartWithDelay(2000)
        def stub = new CallbackStub()
        def init = initWithCallback(DOC, stub.url("/callback"))
        def statusUrl = "${V3}/session/${init.getString('sessionID')}"

        when:
        def trigger = sendTrigger(link('Web2App', init.getString("sessionToken")))

        then: "the trigger answers at once, but nothing has completed yet"
        trigger.statusCode() == 200
        http().get("${statusUrl}?timeoutMs=1000").jsonPath().getString("state") == "RUNNING"
        stub.latch.count == 1

        and: "the session completes after the delay, and only then is the callback fired"
        http().get("${statusUrl}?timeoutMs=5000").jsonPath().getString("state") == "COMPLETE"
        stub.awaitCall(5000)
        stub.verifier.get() == trigger.jsonPath().getString("userChallengeVerifier")

        cleanup:
        stub?.stop()
    }

    def "a completion delay also holds back the withheld callback URL"() {
        given:
        restartWithDelay(1000)
        def token = initWithCallback(DOC, "https://rp.example.com/callback").getString("sessionToken")

        when:
        sendTrigger(link('Web2App', token), [disableCallbackGetRequest: true])

        then:
        http().get("/mock/device-link/callback-url/${token}").statusCode() == 404
        http().get("/mock/device-link/callback-url/${token}?timeoutMs=5000").statusCode() == 200
    }

    def "re-triggering during the completion delay cancels the earlier trigger's callback"() {
        given:
        restartWithDelay(700)
        def stub = new CallbackStub()
        def token = initWithCallback(DOC, stub.url("/callback")).getString("sessionToken")
        sendTrigger(link('Web2App', token))

        when: "a second trigger, which withholds its callback, arrives before the first one's fired"
        sendTrigger(link('Web2App', token), [disableCallbackGetRequest: true])

        then:
        !stub.awaitCall(1500)

        cleanup:
        stub?.stop()
    }

    private void restartWithDelay(long millis) {
        app.stop()
        startMock(certs: new TestCertificateProvider(), delay: Duration.ofMillis(millis))
    }

    /** Posts a trigger with the mandatory fields filled in; {@code extra} overrides or adds to them. */
    private def sendTrigger(String deviceLink, Map extra = [:]) {
        postJson("/mock/device-link", JsonOutput.toJson([documentNumber: DOC, deviceLink: deviceLink, browserCookie: "a=b"] + extra))
    }

    private def initWithCallback(String doc, String callbackUrl, String interactions = null) {
        def interactionsField = interactions ? ',"interactions":"' + interactions + '"' : ""
        def body = """{"relyingPartyName":"${RP_NAME}","signatureProtocol":"ACSP_V2",""" +
                """"signatureProtocolParameters":{"rpChallenge":"YQ=="},"initialCallbackUrl":"${callbackUrl}"${interactionsField}}"""
        postJson("${V3}/authentication/device-link/document/${doc}", body).jsonPath()
    }

    /** A device link with the structure SK documents (the mock doesn't verify the authCode value). */
    private static String link(String type, String token, String sessionType = "auth") {
        def elapsedSeconds = type == "QR" ? "&elapsedSeconds=1" : ""
        "https://smart-id.com/device-link?deviceLinkType=${type}${elapsedSeconds}&sessionToken=${token}" +
                "&sessionType=${sessionType}&version=1.0&lang=eng&authCode=ignored"
    }

    /** A local RP callback endpoint recording the first GET it receives. */
    private static class CallbackStub {
        final latch = new CountDownLatch(1)
        final path = new AtomicReference<String>()
        final verifier = new AtomicReference<String>()
        final Javalin server

        CallbackStub() {
            server = Javalin.create {
                it.startup.showJavalinBanner = false
                it.routes.get("/*") { ctx ->
                    path.set(ctx.path())
                    verifier.set(ctx.queryParam("userChallengeVerifier"))
                    latch.countDown()
                    ctx.result("ok")
                }
            }.start(0)
        }

        String url(String pathAndQuery) { "http://localhost:${server.port()}${pathAndQuery}" }

        boolean awaitCall(long millis) { latch.await(millis, TimeUnit.MILLISECONDS) }

        void stop() { server.stop() }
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
