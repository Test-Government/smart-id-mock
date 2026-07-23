package ee.testgov.smartidmock.outcome;

/** Session end results the mock can produce (RP API v3 {@code result.endResult} values). */
public enum EndResult {
    OK,
    USER_REFUSED,
    USER_REFUSED_INTERACTION,
    WRONG_VC,
    TIMEOUT
}
