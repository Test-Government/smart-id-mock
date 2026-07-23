package ee.testgov.smartidmock

class HealthCheckSpec extends MockSpec {

    def "health endpoint returns ok"() {
        given:
        startMock()

        when:
        def response = http().get("/health")

        then:
        response.statusCode() == 200
        response.jsonPath().getString("status") == "ok"
    }

    def "an unmatched route returns 404, not 500 (request logger must not choke on it)"() {
        given:
        startMock()

        expect:
        http().get("/").statusCode() == 404
        http().get("/nope").statusCode() == 404
    }
}
