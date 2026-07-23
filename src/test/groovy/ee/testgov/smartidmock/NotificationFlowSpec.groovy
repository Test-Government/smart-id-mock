package ee.testgov.smartidmock

import ee.testgov.smartidmock.pki.TestCertificateProvider
import io.restassured.path.json.JsonPath

class NotificationFlowSpec extends MockSpec {

    def setup() {
        startMock(certs: new TestCertificateProvider())
    }

    def "refused account completes with USER_REFUSED and no cert/signature"() {
        when:
        def status = authByDocument("PNOEE-30403039917-MOCK-Q")

        then:
        status.getString("result.endResult") == "USER_REFUSED"
        status.get("cert") == null
        status.get("signature") == null
    }

    def "interaction refusal carries details"() {
        when:
        def status = authByDocument("PNOEE-30403039946-MOCK-Q")

        then:
        status.getString("result.endResult") == "USER_REFUSED_INTERACTION"
        status.getString("result.details.interaction") == "confirmationMessage"
    }

    def "OK authentication produces certificate and ACSP signature"() {
        when:
        def status = authByDocument("PNOEE-40404040009-MOCK-Q")

        then:
        status.getString("result.endResult") == "OK"
        status.getString("signatureProtocol") == "ACSP_V2"
        status.getString("interactionTypeUsed")
        status.getString("signature.userChallenge")   // non-empty: SK returns it and the client rejects empty
        status.getString("cert.value")
        status.getString("cert.certificateLevel") == "QUALIFIED"
        status.getString("signature.signatureAlgorithm") == "rsassa-pss"
        status.getString("signature.signatureAlgorithmParameters.hashAlgorithm") == "SHA-512"
        status.getInt("signature.signatureAlgorithmParameters.saltLength") == 64
    }

    def "OK signature returns a verification code and completes with a signature"() {
        given:
        def body = '{"signatureProtocol":"RAW_DIGEST_SIGNATURE","signatureProtocolParameters":' +
                '{"digest":"YWJjZGVmZ2hpamtsbW5vcA==","signatureAlgorithm":"rsassa-pss"}}'

        when:
        def init = postJson("${V3}/signature/notification/document/PNOEE-50001029996-DEMO-Q", body).jsonPath()
        def status = http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=5000").jsonPath()

        then:
        init.getString("vc.value")
        status.getString("state") == "COMPLETE"
        status.getString("result.endResult") == "OK"
        status.getString("signatureProtocol") == "RAW_DIGEST_SIGNATURE"
        status.getString("signature.value")
    }

    def "linked signature completes with a signature and no verification code"() {
        given:
        def body = '{"signatureProtocol":"RAW_DIGEST_SIGNATURE","linkedSessionID":"prior-cert-choice-session",' +
                '"signatureProtocolParameters":{"digest":"YWJjZGVmZ2hpamtsbW5vcA==","signatureAlgorithm":"rsassa-pss"}}'

        when:
        def init = postJson("${V3}/signature/notification/linked/PNOEE-50001029996-DEMO-Q", body).jsonPath()
        def status = http().get("${V3}/session/${init.getString('sessionID')}?timeoutMs=5000").jsonPath()

        then:
        init.getString("sessionID")
        init.get("vc") == null
        status.getString("state") == "COMPLETE"
        status.getString("signatureProtocol") == "RAW_DIGEST_SIGNATURE"
        status.getString("signature.value")
    }

    def "linked signature without linkedSessionID returns 400"() {
        given:
        def body = '{"signatureProtocol":"RAW_DIGEST_SIGNATURE","signatureProtocolParameters":' +
                '{"digest":"YWJjZGVmZ2hpamtsbW5vcA==","signatureAlgorithm":"rsassa-pss"}}'

        expect:
        postJson("${V3}/signature/notification/linked/PNOEE-50001029996-DEMO-Q", body).statusCode() == 400
    }

    def "certificate choice notification returns a certificate"() {
        when:
        def sessionId = http().post("${V3}/signature/certificate-choice/notification/etsi/PNOEE-40404040009").jsonPath().getString("sessionID")
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath()

        then:
        status.getString("result.endResult") == "OK"
        status.getString("cert.value")
    }

    def "malformed document number returns 400"() {
        expect:
        http().post("${V3}/authentication/notification/document/not-valid").statusCode() == 400
    }

    def "authentication for a well-formed but unknown account returns 404"() {
        expect:
        http().post("${V3}/authentication/notification/document/PNOEE-99999999999-MOCK-Q").statusCode() == 404
        http().post("${V3}/authentication/notification/etsi/PNOEE-99999999999").statusCode() == 404
    }

    def "certificate by document for an unknown account returns 404"() {
        expect:
        http().post("${V3}/signature/certificate/PNOEE-99999999999-MOCK-Q").statusCode() == 404
    }

    private JsonPath authByDocument(String documentNumber) {
        def sessionId = http().post("${V3}/authentication/notification/document/${documentNumber}").jsonPath().getString("sessionID")
        def status = http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath()
        assert status.getString("state") == "COMPLETE"
        status
    }
}
