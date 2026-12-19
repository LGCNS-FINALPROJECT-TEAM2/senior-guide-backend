package com.dotori.guide.session;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class JpaSessionStore implements SessionStore {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final GuideSessionRepository repo;
    private final Clock clock;

    JpaSessionStore(GuideSessionRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    @Override
    public GuideSession create(String accountId) {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        String id = "gs_" + HexFormat.of().formatHex(bytes);
        return repo.save(new GuideSession(id, accountId, clock.instant()));
    }

    @Override
    public Optional<GuideSession> find(String sessionId, String accountId) {
        if (sessionId == null) {
            return Optional.empty();
        }
        return repo.findById(sessionId).filter(s -> s.getAccountId().equals(accountId));
    }

    @Override
    public GuideSession save(GuideSession session) {
        session.touch(clock.instant());
        return repo.save(session);
    }
}
