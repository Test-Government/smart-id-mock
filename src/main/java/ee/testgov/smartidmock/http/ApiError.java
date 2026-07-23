package ee.testgov.smartidmock.http;

/** Minimal error body returned for 4xx responses (e.g. unknown session). */
public record ApiError(int code, String message) {
}
