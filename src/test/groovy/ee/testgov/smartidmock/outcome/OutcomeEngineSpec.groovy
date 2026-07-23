package ee.testgov.smartidmock.outcome

import ee.testgov.smartidmock.http.NotFoundException
import spock.lang.Specification

class OutcomeEngineSpec extends Specification {

    def engine = new OutcomeEngine(new TestAccounts())

    def "#documentNumber resolves to #expected"() {
        expect:
        engine.resolveByDocumentNumber(documentNumber).endResult() == expected

        where:
        documentNumber              || expected
        "PNOEE-40404040009-MOCK-Q"  || EndResult.OK
        "PNOEE-30403039917-MOCK-Q"  || EndResult.USER_REFUSED
        "PNOEE-30403039972-MOCK-Q"  || EndResult.WRONG_VC
        "PNOEE-30403039983-MOCK-Q"  || EndResult.TIMEOUT
        "PNOLV-030403-10016-MOCK-Q" || EndResult.USER_REFUSED   // dashed Latvian identity
    }

    def "USER_REFUSED_INTERACTION carries the interaction type"() {
        when:
        def resolution = engine.resolveByDocumentNumber("PNOEE-30403039939-MOCK-Q")

        then:
        resolution.endResult() == EndResult.USER_REFUSED_INTERACTION
        resolution.interaction() == "verificationCodeChoice"
    }

    def "etsi lookup resolves to the account document number"() {
        when:
        def resolution = engine.resolveBySemanticsIdentifier("PNOEE-30403039917")

        then:
        resolution.endResult() == EndResult.USER_REFUSED
        resolution.documentNumber() == "PNOEE-30403039917-MOCK-Q"
    }

    def "unknown but well-formed document number has no account (404)"() {
        when:
        engine.resolveByDocumentNumber("PNOEE-99999999999-MOCK-Q")
        then:
        thrown(NotFoundException)
    }

    def "unknown but well-formed semantics identifier has no account (404)"() {
        when:
        engine.resolveBySemanticsIdentifier("PNOEE-99999999999")
        then:
        thrown(NotFoundException)
    }

    def "an admin override makes an otherwise-unknown identity resolve"() {
        given:
        engine.setOverride("PNOEE-99999999999-MOCK-Q", EndResult.OK, null, "TESTER", "TESTING")

        expect:
        engine.resolveByDocumentNumber("PNOEE-99999999999-MOCK-Q").endResult() == EndResult.OK
        // and it is reachable via the ETSI (semantics identifier) path too
        engine.resolveBySemanticsIdentifier("PNOEE-99999999999").endResult() == EndResult.OK
    }

    def "malformed document number raises"() {
        when:
        engine.resolveByDocumentNumber("not-a-doc-number")
        then:
        thrown(IllegalArgumentException)
    }

    def "malformed semantics identifier raises"() {
        when:
        engine.resolveBySemanticsIdentifier("garbage")
        then:
        thrown(IllegalArgumentException)
    }

    def "an admin override takes precedence and reset restores the default"() {
        given:
        engine.setOverride("PNOEE-40404040009-MOCK-Q", EndResult.TIMEOUT, null, "TESTER", "TESTING")

        expect:
        engine.resolveByDocumentNumber("PNOEE-40404040009-MOCK-Q").endResult() == EndResult.TIMEOUT

        when:
        engine.resetOverrides()
        then:
        engine.resolveByDocumentNumber("PNOEE-40404040009-MOCK-Q").endResult() == EndResult.OK
    }
}
