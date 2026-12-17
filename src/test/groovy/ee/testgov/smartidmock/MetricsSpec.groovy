package ee.testgov.smartidmock

import ee.testgov.smartidmock.config.MockConfig
import ee.testgov.smartidmock.pki.TestCerts
import io.javalin.Javalin
import io.restassured.response.Response

import java.time.Duration

/**
 * {@code GET /metrics} (README, "Metrics"): the names and labels a dashboard is written against, what
 * a label may hold, and that a scrape is not counted as traffic of the mock.
 */
class MetricsSpec extends MockSpec {

    static final List<String> BUCKETS = ["0.005", "0.01", "0.025", "0.05", "0.1", "0.25", "0.5", "1.0", "2.5", "5.0", "10.0", "30.0", "60.0", "+Inf"]
    static final String REFUSED = "PNOEE-30403039917-MOCK-Q"
    static final String OK = "PNOEE-40404040009-MOCK-Q"
    static final String SIGNATURE = '{"signatureProtocol":"RAW_DIGEST_SIGNATURE","signatureProtocolParameters":' +
            '{"digest":"YWJjZGVmZ2hpamtsbW5vcA==","signatureAlgorithm":"rsassa-pss"}}'
    static final String START = "${V3}/signature/notification/document/{documentNumber}"
    static final String STATUS = "${V3}/session/{sessionId}"

    Javalin pki

    def cleanup() { pki?.stop() }

    def "a scrape is the Prometheus text format and has every name of the contract"() {
        given: "the mock with a PKI to ask, one OK signature and its status"
        startMockWithPki()
        def id = postJson("${V3}/signature/notification/document/${OK}", SIGNATURE).jsonPath().getString("sessionID")
        assert http().get("${V3}/session/${id}?timeoutMs=5000").jsonPath().getString("result.endResult") == "OK"

        when:
        def response = eventually { it.contains('uri="' + STATUS + '"') }
        def text = response.body().asString()

        then:
        response.statusCode() == 200
        response.header("Content-Type") == "text/plain; version=0.0.4; charset=utf-8"

        and: "requests, by method, route and status, as a histogram with the buckets all mocks have"
        sample(text, 'http_server_requests_seconds_count{method="POST",status="200",uri="' + START + '"}') == 1
        sample(text, 'http_server_requests_seconds_count{method="GET",status="200",uri="' + STATUS + '"}') == 1
        text.contains('http_server_requests_seconds_sum{method="POST",status="200",uri="' + START + '"}')
        BUCKETS.every { text.contains('http_server_requests_seconds_bucket{method="POST",status="200",uri="' + START + '",le="' + it + '"}') }

        and: "what the mock holds"
        sample(text, "mock_sessions_live") == 1

        and: "its requests to the PKI: the leaf was issued and fetched"
        sample(text, 'mock_pki_requests_seconds_count{operation="issue",outcome="success"}') >= 1
        sample(text, 'mock_pki_requests_seconds_count{operation="fetch",outcome="success"}') >= 1
        sample(text, 'mock_pki_requests_seconds_count{operation="fetch",outcome="error"}') == 0
        BUCKETS.every { text.contains('mock_pki_requests_seconds_bucket{operation="issue",outcome="success",le="' + it + '"}') }

        and: "the process and the JVM"
        sample(text, "process_cpu_seconds_total") > 0
        text.contains("\nprocess_resident_memory_bytes ")
        text.contains("\njvm_memory_used_bytes{")
        text.contains("\njvm_threads_live_threads ")
    }

    def "a label never holds what a caller wrote: a document number and a session id are the route, a path that is no route is NOT_FOUND"() {
        given:
        startMock()
        def id = postJson("${V3}/signature/notification/document/${REFUSED}", SIGNATURE).jsonPath().getString("sessionID")
        def unknown = UUID.randomUUID().toString()
        http().get("${V3}/session/${id}?timeoutMs=5000")
        http().get("${V3}/session/${unknown}")
        http().get("/made-up-by-the-caller")

        when:
        def text = eventually { it.contains('uri="NOT_FOUND"') }.body().asString()

        then:
        !text.contains(id)
        !text.contains(unknown)
        !text.contains(REFUSED)
        !text.contains("made-up-by-the-caller")
        sample(text, 'http_server_requests_seconds_count{method="GET",status="404",uri="' + STATUS + '"}') == 1
        sample(text, 'http_server_requests_seconds_count{method="GET",status="404",uri="NOT_FOUND"}') == 1
    }

    def "the method label is the request line's method: a method override a caller wrote is in no label"() {
        given:
        startMock()
        http().header("X-HTTP-Method-Override", "MADEUPVERB").get("/health")
        http().get("/health")

        when:
        def text = eventually { it.contains('http_server_requests_seconds_count{method="GET",status="200",uri="/health"}') }.body().asString()

        then:
        !text.contains("MADEUPVERB")
        (text =~ /method="([^"]+)"/).collect { it[1] }.toSet() == ["GET"].toSet()
    }

    def "every series of the requests to the PKI is there before the first request, at 0"() {
        given:
        startMock()

        when:
        def text = http().get("/metrics").body().asString()

        then:
        ["fetch", "issue"].every { operation ->
            ["success", "error", "timeout"].every { outcome ->
                sample(text, 'mock_pki_requests_seconds_count{operation="' + operation + '",outcome="' + outcome + '"}') == 0
            }
        }
        sample(text, "mock_sessions_live") == 0
    }

    def "a PKI that cannot be reached is counted as an error of the issue"() {
        given: "the mock's own provider, with nothing listening where the PKI should be"
        def closed = new ServerSocket(0)
        int nowhere = closed.localPort
        closed.close()
        startMockAt("http://127.0.0.1:${nowhere}")
        expect: "the start needs the certificate and fails"
        postJson("${V3}/signature/notification/document/${OK}", SIGNATURE).statusCode() == 500

        when:
        def text = eventually { !it.contains('mock_pki_requests_seconds_count{operation="issue",outcome="error"} 0.0') }.body().asString()

        then:
        sample(text, 'mock_pki_requests_seconds_count{operation="issue",outcome="error"}') >= 1
        sample(text, 'mock_pki_requests_seconds_count{operation="issue",outcome="success"}') == 0
    }

    def "a scrape is not a request of the mock"() {
        given:
        startMock()
        3.times { http().get("/metrics") }
        http().get("/health")

        when:
        def text = eventually { it.contains('uri="/health"') }.body().asString()

        then:
        !text.contains('uri="/metrics"')
    }

    /** Scrapes until a scrape satisfies the condition: a request is counted after its answer is written. */
    private Response eventually(Closure<Boolean> condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (true) {
            Response response = http().get("/metrics")
            if (condition(response.body().asString())) {
                return response
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no scrape satisfied the condition within 5 s; the last one:\n" + response.body().asString())
            }
            Thread.sleep(20)
        }
    }

    /** The value of a series that is written exactly so. */
    private static double sample(String text, String series) {
        def line = text.readLines().find { it.startsWith(series + " ") }
        assert line != null: "no sample ${series}"
        Double.parseDouble(line.substring(series.length() + 1))
    }

    /** The mock as it runs, with its own provider, and a stand-in for the PKI that issues and serves one leaf. */
    private void startMockWithPki() {
        byte[] p12 = TestCerts.toPkcs12(TestCerts.selfSigned("QUALIFIED"), "test")
        pki = Javalin.create {
            it.startup.showJavalinBanner = false
            it.routes.post("/cas/{ca}/leaves") { ctx -> ctx.status(201).result("{}") }
            it.routes.get("/cas/{ca}/leaves/{code}/{type}.p12") { ctx -> ctx.result(p12) }
        }.start(0)
        startMockAt("http://localhost:${pki.port()}")
    }

    private void startMockAt(String pkiBaseUrl) {
        def config = new MockConfig(0, pkiBaseUrl,
                MockConfig.DEMO_RP_UUID, MockConfig.DEMO_RP_NAME, Duration.ZERO, Duration.ofMinutes(5),
                MockConfig.DEMO_SCHEME_NAME, "http://localhost:8080/device-link", false)
        app = Application.create(config)
        app.start(0)
        port = app.port()
    }
}
