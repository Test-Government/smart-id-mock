package ee.testgov.smartidmock

import ee.testgov.smartidmock.pki.TestCertificateProvider

class AdminAndValidationSpec extends MockSpec {

    static final String DOC = "PNOEE-40404040009-MOCK-Q"

    def setup() {
        startMock(certs: new TestCertificateProvider())
    }

    def "admin override changes outcome and reset restores it"() {
        when:
        putJson("/admin/accounts/${DOC}", '{"endResult":"USER_REFUSED"}')

        then:
        authResult(DOC) == "USER_REFUSED"

        when:
        def reset = http().post("/admin/accounts/reset").statusCode()

        then:
        reset == 200
        authResult(DOC) == "OK"
    }

    def "admin override rejects an unknown endResult"() {
        expect:
        putJson("/admin/accounts/${DOC}", '{"endResult":"BOGUS"}').statusCode() == 400
    }

    def "admin adds an account by semantics identifier, defaulting to a MOCK-Q document number"() {
        when:
        def created = putJson("/admin/accounts/PNOEE-99999999999", '{"endResult":"OK"}').jsonPath()

        then:
        created.getString("documentNumber") == "PNOEE-99999999999-MOCK-Q"
        created.getString("givenName") == "TESTER"       // admin default name
        created.getString("surname") == "TESTING"

        and: "it now resolves OK via the synthesized document number and via the ETSI path"
        authResult("PNOEE-99999999999-MOCK-Q") == "OK"
        authByEtsi("PNOEE-99999999999") == "OK"
    }

    def "admin lists all configured accounts, built-in plus admin-added"() {
        given:
        putJson("/admin/accounts/PNOEE-99999999999", '{"endResult":"OK"}')

        when:
        def accounts = http().get("/admin/accounts").jsonPath()

        then:
        def docs = accounts.getList("accounts.documentNumber")
        docs.contains(DOC)                                // built-in test account
        docs.contains("PNOEE-99999999999-MOCK-Q")         // admin-added

        and: "the admin-added entry is flagged as overridden and carries its semantics identifier + name"
        def added = accounts.getList("accounts").find { it.documentNumber == "PNOEE-99999999999-MOCK-Q" }
        added.overridden == true
        added.semanticsIdentifier == "PNOEE-99999999999"
        added.endResult == "OK"
        added.givenName == "TESTER"
        added.surname == "TESTING"

        and: "a built-in account carries the DEMO name (given OK / surname TEST)"
        def builtin = accounts.getList("accounts").find { it.documentNumber == DOC }
        builtin.givenName == "OK"
        builtin.surname == "TEST"
    }

    def "admin accounts HTML view renders a filterable table"() {
        when:
        def resp = http().get("/admin/accounts.html")

        then:
        resp.statusCode() == 200
        resp.contentType().contains("text/html")
        def html = resp.body().asString()
        html.contains("<table>")
        html.contains("Document number")   // header
        html.contains("id=\"q\"")          // filter box
        html.contains(DOC)                 // a built-in account row
    }

    def "an account not added through admin is unknown (404) on both paths"() {
        expect:
        http().post("${V3}/authentication/notification/document/PNOEE-88888888888-MOCK-Q").statusCode() == 404
        http().post("${V3}/authentication/notification/etsi/PNOEE-88888888888").statusCode() == 404
    }

    def "wrong relying party UUID returns 403"() {
        expect:
        postJson("${V3}/authentication/notification/document/${DOC}",
                '{"relyingPartyUUID":"11111111-1111-1111-1111-111111111111"}').statusCode() == 403
    }

    def "certificate by document returns a certificate"() {
        when:
        def response = postJson("${V3}/signature/certificate/${DOC}", "{}").jsonPath()

        then:
        response.getString("state") == "OK"
        response.getString("cert.value")
        response.getString("cert.certificateLevel") == "QUALIFIED"
    }

    def "admin session inspection reports state"() {
        given:
        def sessionId = http().post("${V3}/authentication/notification/document/${DOC}").jsonPath().getString("sessionID")

        when:
        def view = http().get("/admin/sessions/${sessionId}")

        then:
        view.statusCode() == 200
        view.jsonPath().getString("type") == "AUTHENTICATION"
        view.jsonPath().getString("documentNumber") == DOC
        view.jsonPath().getBoolean("hasCert")
    }

    private String authResult(String documentNumber) {
        def sessionId = http().post("${V3}/authentication/notification/document/${documentNumber}").jsonPath().getString("sessionID")
        http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath().getString("result.endResult")
    }

    private String authByEtsi(String semanticsIdentifier) {
        def sessionId = http().post("${V3}/authentication/notification/etsi/${semanticsIdentifier}").jsonPath().getString("sessionID")
        http().get("${V3}/session/${sessionId}?timeoutMs=5000").jsonPath().getString("result.endResult")
    }
}
