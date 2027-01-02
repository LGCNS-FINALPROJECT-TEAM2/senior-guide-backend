package com.dotori.account.token;

import com.dotori.account.api.ApiException;
import com.dotori.account.phone.PhoneHasher;
import com.dotori.account.token.TokenIssuer.Issued;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 새로 받기 표 바꿔 주기와 로그아웃(C1 /v1/auth/refresh · logout, WBS 5.9.1.1).
 *
 * <p>판단 순서(C1 0.14.0): 계정이 살아 있나 · 이 폰 세션이 끊겼나 → 유예 10초 안의 다시 보내기인가 → 만료 · 이미 씀.
 * 유예는 서버가 처음 바꿔 준 때(used_at)부터 요청이 서버에 도착한 때까지로 잰다. 잠금을 기다린 시간은 넣지 않는다.
 *
 * <p>같은 계정의 바꿔 주기 · 로그아웃은 계정 줄을 잠가 하나씩 처리한다. 메모리에 두는 것이 없어 서버가 둘이어도 같다.
 */
@Service
public class RefreshService {

    public record Renewed(String accountId, Issued tokens) {}

    private static final Logger log = LoggerFactory.getLogger(RefreshService.class);

    private final JdbcClient db;
    private final PhoneHasher hasher;
    private final TokenIssuer issuer;
    private final RefreshReply reply;
    private final TokenProperties props;
    private final Clock clock;

    RefreshService(JdbcClient db, PhoneHasher hasher, TokenIssuer issuer, RefreshReply reply,
            TokenProperties props, Clock clock) {
        this.db = db;
        this.hasher = hasher;
        this.issuer = issuer;
        this.reply = reply;
        this.props = props;
        this.clock = clock;
    }

    private record Row(long id, UUID sessionId, Instant expiresAt, Instant usedAt, boolean revoked, byte[] replyCipher) {}

    /** 401로 답해도 도난 때 끊은 것은 저장돼야 해서 ApiException은 되돌리지 않는다. */
    @Transactional(noRollbackFor = ApiException.class)
    public Renewed refresh(String token, Instant arrivedAt) {
        String hash = hasher.refreshHash(token);
        String accountId = lockAccountOf(hash);
        if (accountId == null) {
            throw invalid();
        }
        Row row = db.sql("""
                SELECT id, session_id, expires_at, used_at, revoked_at IS NOT NULL, reply_cipher
                FROM refresh_token WHERE token_hash = :h FOR UPDATE""")
                .param("h", hash)
                .query((rs, i) -> new Row(rs.getLong(1), rs.getObject(2, UUID.class),
                        instant(rs.getObject(3, OffsetDateTime.class)), instant(rs.getObject(4, OffsetDateTime.class)),
                        rs.getBoolean(5), rs.getBytes(6)))
                .optional().orElse(null);
        if (row == null || row.revoked()) {
            throw invalid();
        }
        if (row.usedAt() != null) {
            return new Renewed(accountId, resend(token, accountId, row, arrivedAt));
        }
        if (!row.expiresAt().isAfter(arrivedAt)) {
            throw invalid();
        }
        Issued next = issuer.renew(accountId, row.sessionId());
        db.sql("UPDATE refresh_token SET used_at = :now, reply_cipher = :r WHERE id = :id")
                .param("now", at(clock.instant())).param("r", reply.lock(token, next)).param("id", row.id()).update();
        return new Renewed(accountId, next);
    }

    /** 이미 바꿔 준 표가 다시 옴. 유예 안이면 방금 준 답 그대로, 지났으면 도난으로 보고 계정의 표를 모두 끊는다. */
    private Issued resend(String token, String accountId, Row row, Instant arrivedAt) {
        if (!arrivedAt.isAfter(row.usedAt().plus(props.refreshReuseGrace()))) {
            if (row.replyCipher() == null) {
                throw invalid();   // 유예 안인데 비워진 경우는 없어야 함. 있어도 도난으로 보지는 않음
            }
            return reply.open(token, row.replyCipher());
        }
        if (row.expiresAt().isAfter(arrivedAt)) {
            int cut = db.sql("""
                    UPDATE refresh_token SET revoked_at = :now, reply_cipher = NULL
                    WHERE account_id = :a AND revoked_at IS NULL""")
                    .param("now", at(clock.instant())).param("a", accountId).update();
            log.warn("used refresh token came back after grace: revoked {} rows of one account", cut);
        }
        throw invalid();
    }

    /** 이 폰의 세션만 끊는다. 모르는 표 · 이미 끊긴 표여도 조용히 끝난다. */
    @Transactional
    public void logout(String token) {
        String hash = hasher.refreshHash(token);
        if (lockAccountOf(hash) == null) {
            return;
        }
        db.sql("""
                UPDATE refresh_token SET revoked_at = :now, reply_cipher = NULL
                WHERE session_id = (SELECT session_id FROM refresh_token WHERE token_hash = :h) AND revoked_at IS NULL""")
                .param("now", at(clock.instant())).param("h", hash).update();
    }

    /** 유예가 끝난 답을 비운다. 유예 끝에 도착해 잠금을 기다리는 요청이 답을 잃지 않게 한 유예만큼 더 둔다. */
    @Scheduled(initialDelayString = "${dotori.token.reply-clean-interval}", fixedDelayString = "${dotori.token.reply-clean-interval}")
    public void dropOldReplies() {
        try {
            db.sql("""
                    UPDATE refresh_token SET reply_cipher = NULL WHERE id IN (
                        SELECT id FROM refresh_token WHERE reply_cipher IS NOT NULL AND used_at < :before
                        FOR UPDATE SKIP LOCKED)""")
                    .param("before", at(clock.instant().minus(props.refreshReuseGrace().multipliedBy(2)))).update();
        } catch (RuntimeException e) {
            log.warn("dropping old refresh replies failed: {}", e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------ 작은 도움들

    /** 표의 주인 계정을 잠그고 번호를 돌려준다. 모르는 표 · 탈퇴한 계정이면 null. */
    private String lockAccountOf(String hash) {
        String accountId = db.sql("SELECT account_id FROM refresh_token WHERE token_hash = :h")
                .param("h", hash).query(String.class).optional().orElse(null);
        if (accountId == null) {
            return null;
        }
        return db.sql("SELECT id FROM account WHERE id = :a AND status = 'ACTIVE' FOR UPDATE")
                .param("a", accountId).query(String.class).optional().orElse(null);
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_INVALID", "log in again", null);
    }

    private static Instant instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }

    private static OffsetDateTime at(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }
}
