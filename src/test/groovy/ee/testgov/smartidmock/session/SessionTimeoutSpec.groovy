package ee.testgov.smartidmock.session

import spock.lang.Specification

/** timeoutMs parsing/bounds, matching real Smart-ID: min 1000, max 120000, default 60500, 400 on non-numeric. */
class SessionTimeoutSpec extends Specification {

    def "#raw resolves to #expected ms"() {
        expect:
        SessionService.clampTimeout(raw) == expected

        where:
        raw      || expected
        null     || 60500L      // omitted -> halfway between bounds
        ""       || 60500L
        "   "    || 60500L
        "5000"   || 5000L
        "0"      || 1000L        // below min -> clamped up
        "999"    || 1000L
        "1000"   || 1000L
        "120000" || 120000L
        "200000" || 120000L      // above max -> clamped down
    }

    def "non-numeric timeoutMs is rejected"() {
        when:
        SessionService.clampTimeout("abc")

        then:
        thrown(IllegalArgumentException)
    }
}
