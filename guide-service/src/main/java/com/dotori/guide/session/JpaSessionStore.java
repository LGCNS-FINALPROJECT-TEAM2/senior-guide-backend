package com.dotori.guide.session;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class JpaSessionStore implements SessionStore {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final GuideSessionRepository repo;
    private final Clock clock;
    private final Duration idle;

    JpaSessionStore(GuideSessionRepository repo, Clock clock, @Value("${dotori.guide.session-idle}") Duration idle) {
        this.idle = idle;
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
        Instant now = clock.instant();
        boolean alive = repo.seen(sessionId, accountId, now, now.minus(idle)) == 1;
        return repo.findById(sessionId).filter(s -> s.getAccountId().equals(accountId) && (alive || s.isEnded()));
    }

    @Override
    public GuideSession save(GuideSession session) {
        session.touch(clock.instant());
        return repo.save(session);
    }
}
