package com.dotori.guide.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 안내 기록을 매일 03:00(한국)에 정리한다(WBS 5.9.1.5). 안내 서비스가 자기 표만 지운다.
 * ① 마지막 요청 뒤 30분이 지나도록 end가 안 온 안내 = EXPIRED로 끝내고 목표를 비움 ② 이 기능 전에 끝난 안내에 남은 목표를 비움
 * ③ 끝난 지 30일이 지난 기록을 지움. 조금씩 나눠 하고, 지금 쓰는 줄은 건너뛰어 서버가 둘이 같이 돌아도 된다.
 */
@Component
public class SessionCleanupJob {

    /** end_type에 남기는 서버 기록 전용 값. 앱이 보내는 C1 endType 목록에는 없음(NO_AI_CONSENT와 같은 방식). */
    static final String EXPIRED = "EXPIRED";

    private static final Logger log = LoggerFactory.getLogger(SessionCleanupJob.class);

    private final JdbcClient db;
    private final Clock clock;
    private final Duration idle;
    private final Duration keep;
    private final int batch;

    SessionCleanupJob(JdbcClient db, Clock clock, @Value("${dotori.guide.session-idle}") Duration idle,
            @Value("${dotori.cleanup.session-keep}") Duration keep, @Value("${dotori.cleanup.batch}") int batch) {
        this.db = db;
        this.clock = clock;
        this.idle = idle;
        this.keep = keep;
        this.batch = batch;
    }

    @Scheduled(cron = "${dotori.cleanup.cron}", zone = "Asia/Seoul")
    public void run() {
        Instant now = clock.instant();
        // 끝난 시각은 정리한 때가 아니라 실제로 만료된 때. 보관 30일도 거기서 센다
        repeat("expired", "UPDATE guide.guide_session SET ended_at = updated_at + make_interval(secs => " + idle.toSeconds()
                + "), end_type = '" + EXPIRED + "', goal = NULL, resume_goal = NULL",
                "ended_at IS NULL AND updated_at <= :t", now.minus(idle));
        repeat("old goals", "UPDATE guide.guide_session SET goal = NULL, resume_goal = NULL",
                "ended_at <= :t AND (goal IS NOT NULL OR resume_goal IS NOT NULL)", now);
        repeat("old sessions", "DELETE FROM guide.guide_session", "ended_at <= :t", now.minus(keep));
    }

    private void repeat(String name, String action, String which, Instant t) {
        String sql = action + " WHERE id IN (SELECT id FROM guide.guide_session WHERE " + which
                + " LIMIT " + batch + " FOR UPDATE SKIP LOCKED)";
        OffsetDateTime at = t.atOffset(ZoneOffset.UTC);
        long total = 0;
        try {
            int n;
            do {
                n = db.sql(sql).param("t", at).update();
                total += n;
            } while (n == batch);
            log.info("cleanup {}: {} rows", name, total);
        } catch (RuntimeException e) {
            log.warn("cleanup {} failed after {} rows: {}", name, total, e.getClass().getSimpleName());
        }
    }
}
