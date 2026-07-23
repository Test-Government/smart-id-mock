package ee.testgov.smartidmock.session;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Storage seam for sessions; default implementation is {@link InMemorySessionStore}. The interface
 * lets an alternative (e.g. Redis-backed) be dropped in without touching flow logic.
 */
public interface SessionStore {

    void save(Session session);

    Optional<Session> find(String sessionId);

    /** Finds a pending device-link session by its session token, if any. */
    Optional<Session> findByDeviceLinkToken(String sessionToken);

    /** Atomically applies {@code mutator} to the stored session, if present. */
    void update(String sessionId, Consumer<Session> mutator);
}
