package ee.testgov.smartidmock.http;

import java.io.Serial;

/** Raised when a request is not permitted (e.g. wrong relying party UUID); mapped to HTTP 403. */
public final class ForbiddenException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ForbiddenException(String message) {
        super(message);
    }
}
