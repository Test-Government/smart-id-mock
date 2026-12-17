package ee.testgov.smartidmock.session;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * In-memory {@link SessionStore} backed by Caffeine; sessions expire {@code ttl} after write.
 */
public final class InMemorySessionStore implements SessionStore {

    private final Cache<String, Session> cache;

    public InMemorySessionStore(Duration ttl) {
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(ttl)
                .build();
    }

    @Override
    public void save(Session session) {
        cache.put(session.sessionId(), session);
    }

    @Override
    public Optional<Session> find(String sessionId) {
        return Optional.ofNullable(cache.getIfPresent(sessionId));
    }

    @Override
    public Optional<Session> findByDeviceLinkToken(String sessionToken) {
        if (sessionToken == null) {
            return Optional.empty();
        }
        return cache.asMap().values().stream()
                .filter(session -> session.deviceLink() != null
                        && sessionToken.equals(session.deviceLink().sessionToken()))
                .findFirst();
    }

    /** The sessions the store holds and still finds: those past their retention are dropped first. */
    public long live() {
        cache.cleanUp();
        return cache.estimatedSize();
    }

    @Override
    public void update(String sessionId, Consumer<Session> mutator) {
        cache.asMap().computeIfPresent(sessionId, (id, session) -> {
            mutator.accept(session);
            return session;
        });
    }
}
