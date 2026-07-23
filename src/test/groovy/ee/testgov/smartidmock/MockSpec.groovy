package ee.testgov.smartidmock

import ee.testgov.smartidmock.config.MockConfig
import ee.testgov.smartidmock.pki.CertificateProvider
import io.javalin.Javalin
import io.restassured.RestAssured
import io.restassured.http.ContentType
import io.restassured.response.Response
import io.restassured.specification.RequestSpecification
import spock.lang.Specification

import java.time.Duration

/**
 * Base spec: boots the mock on a random port with rest-assured helpers. {@code startMock} takes
 * optional {@code certs} and {@code delay}; the default cert provider throws (fine for non-OK flows
 * that never fetch a certificate).
 */
abstract class MockSpec extends Specification {

    static final String V3 = MockConfig.V3_BASE_PATH

    Javalin app
    int port

    protected void startMock(Map opts = [:]) {
        CertificateProvider certs = (opts.certs ?: noCerts()) as CertificateProvider
        Duration delay = (opts.delay ?: Duration.ZERO) as Duration
        def config = new MockConfig(0, "http://eid-test-pki:8082",
                MockConfig.DEMO_RP_UUID, MockConfig.DEMO_RP_NAME, delay, Duration.ofMinutes(5),
                MockConfig.DEMO_SCHEME_NAME, "http://localhost:8080/device-link", false)
        app = Application.create(config, certs)
        app.start(0)
        port = app.port()
    }

    def cleanup() { app?.stop() }

    protected RequestSpecification http() { RestAssured.given().port(port) }

    protected Response postJson(String path, String body) {
        http().contentType(ContentType.JSON).body(body).post(path)
    }

    protected Response putJson(String path, String body) {
        http().contentType(ContentType.JSON).body(body).put(path)
    }

    private static CertificateProvider noCerts() {
        { documentNumber, type -> throw new UnsupportedOperationException("no cert provider configured") } as CertificateProvider
    }
}
