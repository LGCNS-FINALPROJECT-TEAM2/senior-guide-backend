package com.dotori.account.phone;

import com.dotori.account.api.ApiException;
import com.dotori.account.token.TokenIssuer;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * C1b 휴대폰 가입 · 로그인(C1 /v1/auth/phone/signup · login, 0.13.0 ~ 0.15.4).
 *
 * <p>같은 번호로 계정 두 개가 생기지 않게 하는 벽은 두 겹이다.
 * ① 번호별 한도 줄(phone_guard)을 잠가(FOR UPDATE) 같은 번호의 가입 · 로그인을 한 번에 하나씩 처리한다(보내기 · 확인과 같은 잠금 순서).
 * ② 그래도 새면 login_method UNIQUE(type, subject)가 막고, 그 충돌은 409 PHONE_TAKEN으로 바꾼다.
 *
 * <p>번호 확인 표(phone_verify_token.state) 규칙(C1 PhoneVerifyResult 예외 · signup 설명 ②):
 * NEW → 가입 성공 SIGNUP_USED / 로그인 성공 LOGIN_USED. SIGNUP_USED 표로 다시 가입 → 409(계정 더 안 만듦),
 * SIGNUP_USED 표로 로그인 → 한 번 더 받음(→ LOGIN_USED). LOGIN_USED · 만료 · 없음 · 다른 번호 → 403 PHONE_VERIFY_REQUIRED.
 */
@Service
public class PhoneAccountService {

    public record Signed(String accountId, TokenIssuer.Issued tokens) {}

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient db;
    private final PhoneHasher hasher;
    private final TokenIssuer tokens;
    private final Clock clock;

    public PhoneAccountService(JdbcClient db, PhoneHasher hasher, TokenIssuer tokens, Clock clock) {
        this.db = db;
        this.hasher = hasher;
        this.tokens = tokens;
        this.clock = clock;
    }

    /** /verify의 registered: 이 번호로 가입한 살아 있는 계정이 있나(PhoneCodeService도 같은 SQL을 씀). */
    static boolean registered(JdbcClient db, String phoneKey) {
        return accountOf(db, phoneKey) != null;
    }

    @Transactional
    public Signed signup(String phoneNumber, String phoneVerifyToken) {
        Instant now = clock.instant();
        String phoneKey = hasher.phoneKey(phoneNumber);
        lockGuard(phoneKey);
        String state = usableTokenState(phoneVerifyToken, phoneKey, now);
        // ② 내 가입은 됐는데 답만 잃고 같은 표로 다시 옴 → 409, 이 표는 로그인에 한 번 더 쓸 수 있음
        if ("SIGNUP_USED".equals(state)) {
            throw taken();
        }
        // ① 다른 폰(다른 표)이 먼저 가입함 → 409, 내 표는 NEW 그대로라 로그인에 씀
        if (accountOf(phoneKey) != null) {
            throw taken();
        }
        String accountId = "acc_" + HexFormat.of().formatHex(randomBytes(12));
        try {
            db.sql("INSERT INTO account (id, status, created_at) VALUES (:id, 'ACTIVE', :now)")
                    .param("id", accountId).param("now", at(now)).update();
            db.sql("""
                    INSERT INTO login_method (account_id, type, subject, created_at, last_used_at)
                    VALUES (:id, 'PHONE', :pk, :now, :now)""")
                    .param("id", accountId).param("pk", phoneKey).param("now", at(now)).update();
        } catch (DuplicateKeyException e) {
            // 잠금 밖에서 같은 번호 줄이 생긴 경우의 마지막 벽(이 트랜잭션은 되돌려짐)
            throw taken();
        }
        markToken(phoneVerifyToken, "SIGNUP_USED");
        return new Signed(accountId, tokens.issue(accountId));
    }

    @Transactional
    public Signed login(String phoneNumber, String phoneVerifyToken) {
        Instant now = clock.instant();
        String phoneKey = hasher.phoneKey(phoneNumber);
        lockGuard(phoneKey);
        usableTokenState(phoneVerifyToken, phoneKey, now);
        String accountId = accountOf(phoneKey);
        if (accountId == null) {
            // 그 사이 탈퇴 등. 표는 바꾸지 않음(이 트랜잭션은 되돌려짐). 앱은 번호 화면(104)부터
            throw new ApiException(HttpStatus.UNAUTHORIZED, "LOGIN_FAILED", "no account for this phone", null);
        }
        db.sql("UPDATE login_method SET last_used_at = :now WHERE type = 'PHONE' AND subject = :pk")
                .param("now", at(now)).param("pk", phoneKey).update();
        markToken(phoneVerifyToken, "LOGIN_USED");
        return new Signed(accountId, tokens.issue(accountId));
    }

    // ------------------------------------------------------------------ 탈퇴(WithdrawService의 트랜잭션 안에서만 부름)

    /** 이 계정의 번호별 한도 줄을 잠그고 그 번호들(phone_key)을 돌려준다. 같은 번호의 가입 · 로그인 · 인증은 탈퇴가 끝날 때까지 기다린다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> lockPhonesOf(String accountId) {
        List<String> keys = db.sql("SELECT subject FROM login_method WHERE account_id = :a AND type = 'PHONE' ORDER BY subject")
                .param("a", accountId).query(String.class).list();
        keys.forEach(this::lockGuard);
        return keys;
    }

    /** 남은 인증번호와 번호 확인 표를 지운다. 한도 줄(phone_guard)은 남긴다: 탈퇴하고 다시 가입해 하루 5통 한도를 피하지 못하게. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetVerifications(List<String> phoneKeys) {
        for (String key : phoneKeys) {
            db.sql("DELETE FROM phone_code WHERE phone_key = :pk").param("pk", key).update();
            db.sql("DELETE FROM phone_verify_token WHERE phone_key = :pk").param("pk", key).update();
        }
    }

    // ------------------------------------------------------------------ 작은 도움들

    /**
     * 표를 잠가서 읽고, 가입 · 로그인에 쓸 수 있으면 상태(NEW · SIGNUP_USED)를 돌려준다.
     * 없음 · 다른 번호 · 만료 · 로그인에 이미 씀 → 403 PHONE_VERIFY_REQUIRED(C1 PhoneVerifyRequired, 넷 다 같은 답).
     */
    private String usableTokenState(String token, String phoneKey, Instant now) {
        var row = db.sql("""
                SELECT phone_key, state, expires_at FROM phone_verify_token WHERE token_hash = :h FOR UPDATE""")
                .param("h", hasher.tokenHash(token))
                .query((rs, i) -> new TokenRow(rs.getString(1), rs.getString(2),
                        rs.getObject(3, OffsetDateTime.class).toInstant()))
                .optional().orElse(null);
        if (row == null || !PhoneHasher.sameHash(row.phoneKey(), phoneKey) || !row.expiresAt().isAfter(now)
                || "LOGIN_USED".equals(row.state())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "PHONE_VERIFY_REQUIRED", "verify the phone again", null);
        }
        return row.state();
    }

    private record TokenRow(String phoneKey, String state, Instant expiresAt) {}

    private void markToken(String token, String state) {
        db.sql("UPDATE phone_verify_token SET state = :s WHERE token_hash = :h")
                .param("s", state).param("h", hasher.tokenHash(token)).update();
    }

    private String accountOf(String phoneKey) {
        return accountOf(db, phoneKey);
    }

    private static String accountOf(JdbcClient db, String phoneKey) {
        return db.sql("""
                SELECT a.id FROM login_method m JOIN account a ON a.id = m.account_id
                WHERE m.type = 'PHONE' AND m.subject = :pk AND a.status = 'ACTIVE'""")
                .param("pk", phoneKey).query(String.class).optional().orElse(null);
    }

    /** PhoneCodeService와 같은 잠금(번호별 한도 줄). 없으면 만들고 잠근다. */
    private void lockGuard(String phoneKey) {
        db.sql("INSERT INTO phone_guard (phone_key) VALUES (:pk) ON CONFLICT DO NOTHING").param("pk", phoneKey).update();
        db.sql("SELECT phone_key FROM phone_guard WHERE phone_key = :pk FOR UPDATE")
                .param("pk", phoneKey).query(String.class).single();
    }

    private static ApiException taken() {
        return new ApiException(HttpStatus.CONFLICT, "PHONE_TAKEN", "phone already registered", null);
    }

    private static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    private static OffsetDateTime at(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }
}
