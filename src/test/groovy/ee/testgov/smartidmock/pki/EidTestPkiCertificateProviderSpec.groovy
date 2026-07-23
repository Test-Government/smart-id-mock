package ee.testgov.smartidmock.pki

import ee.testgov.smartidmock.outcome.DocumentNumber
import io.javalin.Javalin
import spock.lang.Specification

import java.util.concurrent.atomic.AtomicReference

class EidTestPkiCertificateProviderSpec extends Specification {

    Javalin pkiStub

    def cleanup() { pkiStub?.stop() }

    def "issues a leaf and loads key material from PKCS#12"() {
        given:
        byte[] p12 = TestCerts.toPkcs12(TestCerts.selfSigned("QUALIFIED"), "test")
        def issuedPath = new AtomicReference<String>()
        def issuedBody = new AtomicReference<String>()
        pkiStub = Javalin.create {
            it.startup.showJavalinBanner = false
            it.routes.post("/cas/{ca}/leaves") { ctx -> issuedPath.set(ctx.path() + "?" + ctx.queryString()); issuedBody.set(ctx.body()); ctx.status(201).result("{}") }
            it.routes.get("/cas/{ca}/leaves/{code}/{type}.p12") { ctx -> ctx.result(p12) }
        }.start(0)

        when:
        def provider = new EidTestPkiCertificateProvider("http://localhost:${pkiStub.port()}")
        def result = provider.forIdentity(DocumentNumber.parse("PNOEE-40404040009-MOCK-Q"), LeafType.AUTH, new PersonName("OK", "TEST"))

        then:
        result.certificate() != null
        result.privateKey() != null
        result.certificateLevel() == "QUALIFIED"
        issuedPath.get().contains("/cas/community-eidq2024e/leaves")
        issuedPath.get().contains("country=EE")
        issuedBody.get().contains('"given":"OK"')      // the passed name reaches issuance
        issuedBody.get().contains('"surname":"TEST"')
    }

    def "same code in different countries is issued and fetched per country (no cross-country collision)"() {
        given:
        byte[] p12 = TestCerts.toPkcs12(TestCerts.selfSigned("QUALIFIED"), "test")
        def issuedCountries = [].asSynchronized()
        def fetchedCountries = [].asSynchronized()
        pkiStub = Javalin.create {
            it.startup.showJavalinBanner = false
            it.routes.post("/cas/{ca}/leaves") { ctx -> issuedCountries << ctx.queryParam("country"); ctx.status(201).result("{}") }
            it.routes.get("/cas/{ca}/leaves/{code}/{type}.p12") { ctx -> fetchedCountries << ctx.queryParam("country"); ctx.result(p12) }
        }.start(0)
        def provider = new EidTestPkiCertificateProvider("http://localhost:${pkiStub.port()}")

        when: "the same numeric code is used for an Estonian and a Lithuanian identity"
        provider.forIdentity(DocumentNumber.parse("PNOEE-40404040009-MOCK-Q"), LeafType.AUTH, new PersonName("OK", "TEST"))
        provider.forIdentity(DocumentNumber.parse("PNOLT-40404040009-MOCK-Q"), LeafType.AUTH, new PersonName("OK", "TEST"))

        then: "both countries are issued and fetched separately (country is part of the key), not served from a code-only cache"
        issuedCountries.toSet() == ["EE", "LT"] as Set
        fetchedCountries.toSet() == ["EE", "LT"] as Set
    }

    def "strips the Latvian code separator for issuance"() {
        given:
        byte[] p12 = TestCerts.toPkcs12(TestCerts.selfSigned("QUALIFIED"), "test")
        def code = new AtomicReference<String>()
        pkiStub = Javalin.create {
            it.startup.showJavalinBanner = false
            it.routes.post("/cas/{ca}/leaves") { ctx -> ctx.status(201).result("{}") }
            it.routes.get("/cas/{ca}/leaves/{code}/{type}.p12") { ctx -> code.set(ctx.pathParam("code")); ctx.result(p12) }
        }.start(0)

        when:
        new EidTestPkiCertificateProvider("http://localhost:${pkiStub.port()}")
                .forIdentity(DocumentNumber.parse("PNOLV-030403-10016-MOCK-Q"), LeafType.SIGN, new PersonName("OK", "TEST"))

        then:
        code.get() == "03040310016"
    }
}
