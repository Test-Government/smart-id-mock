package ee.testgov.smartidmock.http;

import java.io.Serial;

/**
 * Raised when the identity addressed by a request has no Smart-ID account (not a known test account
 * and no admin override); mapped to HTTP 404, matching the real Smart-ID user-account-not-found response.
 */
public final class NotFoundException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public NotFoundException(String message) {
        super(message);
    }
}
