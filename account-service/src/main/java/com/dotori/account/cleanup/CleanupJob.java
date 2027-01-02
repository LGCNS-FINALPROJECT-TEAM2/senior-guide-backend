package com.dotori.account.cleanup;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 기간이 지난 인증번호 · 번호 확인 표 · 새로 받기 표 · 번호별 발송 기록을 매일 03:00(한국)에 지운다(WBS 5.9.1.5).
 *
 * <p>한 번에 조금씩(batch) 지우고 바로 커밋해 로그인이 오래 기다리지 않는다. 지금 누가 쓰는 줄은 건너뛰고 다음 날 지운다.
 * 서버가 둘이 같이 돌아도 서로 다른 줄을 지운다. 하나가 실패해도 나머지는 계속한다.
 */
@Component
public class CleanupJob {

    private static final Logger log = LoggerFactory.getLogger(CleanupJob.class);

    private final JdbcClient db;
    private final Clock clock;
    private final CleanupProperties props;

    CleanupJob(JdbcClient db, Clock clock, CleanupProperties props) {
        this.db = db;
        this.clock = clock;
        this.props = props;
    }

    @Scheduled(cron = "${dotori.cleanup.cron}", zone = "Asia/Seoul")
    public void run() {
        OffsetDateTime now = clock.instant().atOffset(ZoneOffset.UTC);
        delete("phone_code", "verify_id", "expires_at <= :now", now);
        delete("phone_verify_token", "token_hash", "expires_at <= :now", now);
        delete("refresh_token", "id", "expires_at <= :now", now);
        // 하루 5통 한도를 세는 줄이라 탈퇴 때가 아니라 여기서만 지운다. 아직 막힌 번호는 남긴다
        delete("phone_guard", "phone_key", "(last_sent_at IS NULL OR last_sent_at <= :guardCut)"
                + " AND (blocked_until IS NULL OR blocked_until <= :now)", now);
    }

    private void delete(String table, String key, String old, OffsetDateTime now) {
        String sql = "DELETE FROM " + table + " WHERE " + key + " IN (SELECT " + key + " FROM " + table
                + " WHERE " + old + " LIMIT " + props.batch() + " FOR UPDATE SKIP LOCKED)";
        long total = 0;
        try {
            int n;
            do {
                n = db.sql(sql).param("now", now).param("guardCut", now.minus(props.phoneGuardKeep())).update();
                total += n;
            } while (n == props.batch());
            log.info("cleanup {}: {} rows", table, total);
        } catch (RuntimeException e) {
            log.warn("cleanup {} failed after {} rows: {}", table, total, e.getClass().getSimpleName());
        }
    }
}
