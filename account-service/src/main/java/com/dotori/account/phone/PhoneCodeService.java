package com.dotori.account.phone;

import com.dotori.account.api.ApiException;
import com.dotori.account.sms.SmsSender;
import com.dotori.account.sms.SmsUnknownException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * C1a의 판단 로직 전부: 인증번호 보내기(sendCode)와 확인하기(verify).
 *
 * 상태는 모두 DB 표 3개에만 있고 이 객체는 아무것도 기억하지 않는다(결정_기록 12/19 C1a ②).
 * 그래서 계정 서버가 2대여도 1번이 보낸 번호를 2번이 확인할 수 있다.
 * 같은 번호로 요청 두 개가 동시에 와도 phone_guard 줄을 잠가(FOR UPDATE) 한 번에 하나씩 처리한다.
 */
@Service
public class PhoneCodeService {

    public record Issued(String verifyId, long codeExpiresInSeconds, long resendAfterMs) {}

    public record Verified(String phoneVerifyToken, boolean registered, long expiresInSeconds) {}

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient db;
    private final PhoneHasher hasher;
    private final SmsSender sms;
    private final Clock clock;
    private final PhoneProperties props;
    private final String fixedCode;

    public PhoneCodeService(JdbcClient db, PhoneHasher hasher, SmsSender sms, Clock clock, PhoneProperties props,
            Environment env) {
        this.db = db;
        this.hasher = hasher;
        this.sms = sms;
        this.clock = clock;
        this.props = props;
        this.fixedCode = DevFixedCode.resolve(props.devFixedCode(), env);
    }

    // ------------------------------------------------------------------ 보내기

    /**
     * POST /v1/auth/phone/code. 판단 순서: 막힘 → 60초에 1번 → 하루 5통 → 앞 번호 끝내기 → 새 번호 저장 → 문자.
     * 가입한 번호인지는 여기서 절대 다르게 답하지 않는다(번호를 넣어 회원 여부를 알아내지 못하게, C1).
     * 문자가 확실히 안 나갔으면 예외가 나가면서 이 트랜잭션 전체가 되돌려진다(보낸 수도 안 올라감).
     * 나갔는지 모르면(SmsUnknownException) 되돌리지 않는다: 되돌리면 업체가 느릴 때 60초 · 하루 5통 한도 없이
     * 문자가 계속 나가고 요금이 붙는다. 어르신은 60초 뒤 새 번호를 받는다.
     */
    @Transactional(noRollbackFor = SmsUnknownException.class)
    public Issued sendCode(String phoneNumber) {
        Instant now = clock.instant();
        String phoneKey = hasher.phoneKey(phoneNumber);
        Guard g = lockGuard(phoneKey);

        if (g.blockedUntil() != null && g.blockedUntil().isAfter(now)) {
            throw blocked(Duration.between(now, g.blockedUntil()));
        }
        if (g.lastSentAt() != null) {
            Instant next = g.lastSentAt().plus(props.resendInterval());
            if (next.isAfter(now)) {
                throw rateLimited(Duration.between(now, next));
            }
        }
        LocalDate today = LocalDate.ofInstant(now, props.dayZone());
        int sentToday = today.equals(g.sentDay()) ? g.sentToday() : 0;
        if (sentToday >= props.dailyPerPhone()) {
            Instant tomorrow = today.plusDays(1).atStartOfDay(props.dayZone()).toInstant();
            throw rateLimited(Duration.between(now, tomorrow));
        }

        // 같은 번호의 앞 인증번호는 못 쓰게(C1: 다시 부르면 앞 번호는 끝)
        db.sql("UPDATE phone_code SET closed_at = :now WHERE phone_key = :pk AND closed_at IS NULL")
                .param("now", at(now)).param("pk", phoneKey).update();

        String verifyId = "vfy_" + randomText(16);
        String code = fixedCode != null ? fixedCode : String.format("%06d", RANDOM.nextInt(1_000_000));
        db.sql("""
                INSERT INTO phone_code (verify_id, phone_key, code_hash, expires_at, created_at)
                VALUES (:id, :pk, :hash, :exp, :now)""")
                .param("id", verifyId).param("pk", phoneKey).param("hash", hasher.codeHash(verifyId, code))
                .param("exp", at(now.plus(props.codeTtl()))).param("now", at(now))
                .update();
        db.sql("""
                UPDATE phone_guard SET last_sent_at = :now, sent_day = :day, sent_today = :n
                WHERE phone_key = :pk""")
                .param("now", at(now)).param("day", today).param("n", sentToday + 1).param("pk", phoneKey)
                .update();

        sms.send(phoneNumber, smsText(code));
        return new Issued(verifyId, props.codeTtl().toSeconds(), props.resendInterval().toMillis());
    }

    // ------------------------------------------------------------------ 확인하기

    /**
     * POST /v1/auth/phone/verify. 판단 순서: 번호 줄 있나 → (한도 줄 잠금) → 막힘 → 안 끝났나 · 안 지났나 → 맞나 → 표 발급.
     * 틀렸을 때도 「틀린 수 +1」은 DB에 남아야 하므로, ApiException이 나가도 되돌리지 않는다(noRollbackFor).
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Verified verify(String verifyId, String code) {
        Instant now = clock.instant();
        // 잠그는 순서는 보내기와 같게 「번호별 한도 줄 → 인증번호 줄」. 순서가 엇갈리면 같은 번호의 보내기 · 확인이
        // 동시에 올 때 서로를 기다리다 둘 다 멈출 수 있다(교착). 그래서 먼저 어느 번호인지만 보고, 한도 줄을 잠근 뒤 다시 읽는다.
        String phoneKey = db.sql("SELECT phone_key FROM phone_code WHERE verify_id = :id")
                .param("id", verifyId).query(String.class).optional().orElse(null);
        if (phoneKey == null) {
            throw expired();
        }
        Guard g = lockGuard(phoneKey);
        // 막힘을 먼저 본다: 막힌 동안은 어떤 인증번호든 「10분 뒤에」(429). 「다시 받아 주세요」(401)를 먼저 주면
        // 어르신이 다시 받으려다 또 막힘을 만나 두 번 헛걸음
        if (g.blockedUntil() != null && g.blockedUntil().isAfter(now)) {
            throw blocked(Duration.between(now, g.blockedUntil()));
        }
        // 이 번호의 인증번호 줄은 한도 줄을 잠근 쪽만 바꾸므로, 여기서 읽은 값은 이 트랜잭션이 끝날 때까지 그대로다
        CodeRow row = db.sql("SELECT phone_key, code_hash, expires_at, closed_at FROM phone_code WHERE verify_id = :id")
                .param("id", verifyId)
                .query((rs, i) -> new CodeRow(rs.getString(1), rs.getString(2),
                        instant(rs.getObject(3, OffsetDateTime.class)), instant(rs.getObject(4, OffsetDateTime.class))))
                .optional().orElse(null);
        // 이미 끝난 번호 · 10분 지난 번호는 모르는 번호와 같은 답(C1 VERIFY_EXPIRED, 다시 받기)
        // 한도 줄을 기다리는 사이 탈퇴가 지운 번호도 같음
        if (row == null || row.closedAt() != null || !row.expiresAt().isAfter(now)) {
            throw expired();
        }

        if (!PhoneHasher.sameHash(row.codeHash(), hasher.codeHash(verifyId, code))) {
            int wrong = g.wrongCount() + 1;
            if (wrong >= props.maxWrong()) {
                // 5번째 틀림: 번호를 10분 막고, 이 인증번호도 끝냄. 막힘이 풀리면 틀린 수는 0부터
                db.sql("UPDATE phone_guard SET wrong_count = 0, blocked_until = :until WHERE phone_key = :pk")
                        .param("until", at(now.plus(props.block()))).param("pk", row.phoneKey()).update();
                closeCode(verifyId, now);
                throw blocked(props.block());
            }
            db.sql("UPDATE phone_guard SET wrong_count = :w WHERE phone_key = :pk")
                    .param("w", wrong).param("pk", row.phoneKey()).update();
            throw new ApiException(HttpStatus.UNAUTHORIZED, "VERIFY_FAILED", "code does not match", null);
        }

        // 맞음: 인증번호는 한 번만(끝냄), 틀린 수 0, 번호 확인 표 발급
        closeCode(verifyId, now);
        db.sql("UPDATE phone_guard SET wrong_count = 0 WHERE phone_key = :pk").param("pk", row.phoneKey()).update();

        String token = randomText(32);
        db.sql("""
                INSERT INTO phone_verify_token (token_hash, phone_key, state, expires_at, created_at)
                VALUES (:hash, :pk, 'NEW', :exp, :now)""")
                .param("hash", hasher.tokenHash(token)).param("pk", row.phoneKey())
                .param("exp", at(now.plus(props.verifyTokenTtl()))).param("now", at(now))
                .update();

        // registered: 이 번호로 가입한 살아 있는 계정이 있나(C1b account · login_method). 번호를 맞힌 뒤에만 알려 줌
        boolean registered = PhoneAccountService.registered(db, row.phoneKey());
        return new Verified(token, registered, props.verifyTokenTtl().toSeconds());
    }

    // ------------------------------------------------------------------ 작은 도움들

    private record Guard(int wrongCount, Instant blockedUntil, Instant lastSentAt, LocalDate sentDay, int sentToday) {}

    private record CodeRow(String phoneKey, String codeHash, Instant expiresAt, Instant closedAt) {}

    /**
     * 번호별 한도 줄을 (없으면 만들고) 잠가서 읽는다. 트랜잭션이 끝날 때까지 같은 번호의 다른 요청은 기다린다.
     * 한 문장으로 하는 이유: 만들기와 잠그기 사이에 정리 작업이 그 줄을 지우면 읽을 줄이 없어진다.
     */
    private Guard lockGuard(String phoneKey) {
        return db.sql("""
                INSERT INTO phone_guard (phone_key) VALUES (:pk)
                ON CONFLICT (phone_key) DO UPDATE SET phone_key = excluded.phone_key
                RETURNING wrong_count, blocked_until, last_sent_at, sent_day, sent_today""")
                .param("pk", phoneKey)
                .query((rs, i) -> new Guard(rs.getInt(1),
                        instant(rs.getObject(2, OffsetDateTime.class)), instant(rs.getObject(3, OffsetDateTime.class)),
                        rs.getObject(4, LocalDate.class), rs.getInt(5)))
                .single();
    }

    private void closeCode(String verifyId, Instant now) {
        db.sql("UPDATE phone_code SET closed_at = :now WHERE verify_id = :id")
                .param("now", at(now)).param("id", verifyId).update();
    }

    /** C4 sms_format: 「[도토리] 인증번호 {code}」 + 줄바꿈 + 앱 해시. 앱 해시가 미정이면 끝줄 없이. */
    private String smsText(String code) {
        String hash = props.appHash();
        return "[도토리] 인증번호 " + code + (hash == null || hash.isBlank() ? "" : "\n" + hash);
    }

    private static ApiException expired() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "VERIFY_EXPIRED", "request a new code", null);
    }

    private static ApiException rateLimited(Duration wait) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "too many codes", seconds(wait));
    }

    private static ApiException blocked(Duration wait) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_BLOCKED", "too many wrong codes", seconds(wait));
    }

    /** Retry-After는 초 단위 정수, 1 이상(C1 RetryAfter). 남은 시간을 올림. */
    private static long seconds(Duration d) {
        long s = (d.toMillis() + 999) / 1000;
        return Math.max(1, s);
    }

    private static String randomText(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static OffsetDateTime at(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }
}
