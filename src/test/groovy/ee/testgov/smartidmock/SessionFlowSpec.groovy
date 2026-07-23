package ee.testgov.smartidmock

import ee.testgov.smartidmock.pki.TestCertificateProvider

import java.time.Duration

class SessionFlowSpec extends MockSpec {

    static final String DOC = "PNOEE-40404040009-MOCK-Q"

    def "notification init then poll completes with OK"() {
        given:
        startMock(certs: new TestCertificateProvider())

        when:
        def sessionId = http().post("${V3}/authentication/notification/document/${DOC}").jsonPath().getString("sessionID")
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=5000")

        then:
        status.statusCode() == 200
        status.jsonPath().getString("state") == "COMPLETE"
        status.jsonPath().getString("result.endResult") == "OK"
        status.jsonPath().getString("result.documentNumber") == DOC
    }

    def "poll returns RUNNING when the timeout elapses before completion"() {
        given:
        startMock(certs: new TestCertificateProvider(), delay: Duration.ofMinutes(1))

        when:
        def sessionId = http().post("${V3}/authentication/notification/document/${DOC}").jsonPath().getString("sessionID")
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=0")

        then:
        status.statusCode() == 200
        status.jsonPath().getString("state") == "RUNNING"
        status.jsonPath().get("result") == null
    }

    def "unknown session returns 404"() {
        given:
        startMock()

        expect:
        http().get("${V3}/session/does-not-exist?timeoutMs=0").statusCode() == 404
    }

    def "non-numeric timeoutMs returns 400 (like the real service)"() {
        given:
        startMock()

        expect:
        http().get("${V3}/session/anything?timeoutMs=abc").statusCode() == 400
    }
}
