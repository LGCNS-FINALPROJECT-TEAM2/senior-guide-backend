package com.dotori.account.consent;

import com.dotori.account.api.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 동의 저장 · 조회(C1 /v1/account/consents, PLT-17). 지금 값 = consent_event에서 항목마다 가장 나중 줄.
 *
 * <p>저장은 계정 줄을 잠그고(FOR UPDATE) 지금 값과 비교해 달라진 항목만 한 줄 더한다.
 * 그래서 앱이 답을 못 받아 같은 요청을 다시 보내도 줄과 시각이 그대로고, 여러 항목 중 일부만 저장되는 일도 없다.
 * 안내 서비스는 같은 DB의 뷰(consent_current)를 AI를 부르기 전마다 읽어, 저장이 끝나면 다음 요청부터 바뀐 값이 쓰인다.
 */
@Service
public class ConsentService {

    /** C1 ConsentState의 한 항목. 한 번도 안 골랐으면 termsVersion · updatedAt이 null. */
    record State(ConsentType type, boolean agreed, String termsVersion, Instant updatedAt) {}

    /** 문구를 본 적 없는 항목을 탈퇴로 끌 때 남기는 판 이름. */
    private static final String WITHDRAWN_VERSION = "account-withdrawn";

    private final JdbcClient db;
    private final Clock clock;

    ConsentService(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<State> get(String accountId) {
        requireActive(accountId, "");
        return state(accountId);
    }

    @Transactional
    public List<State> put(String accountId, List<ConsentRequest.Choice> choices) {
        requireActive(accountId, " FOR UPDATE");
        Map<ConsentType, State> now = latest(accountId);
        OffsetDateTime at = clock.instant().atOffset(ZoneOffset.UTC);
        for (var c : choices) {
            State old = now.get(c.type());
            if (old != null && old.agreed() == c.agreed() && old.termsVersion().equals(c.termsVersion())) {
                continue;
            }
            insert(accountId, c.type(), c.agreed(), c.termsVersion(), at);
        }
        return state(accountId);
    }

    /**
     * 탈퇴: 켜져 있는 항목을 모두 끈다(계정 줄을 잠근 WithdrawService의 트랜잭션 안에서만 부름).
     * 고른 적 없이 기본으로 켜진 경로 공유도 끔으로 남긴다. 줄이 없으면 켬으로 읽히기 때문.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawAll(String accountId) {
        OffsetDateTime at = clock.instant().atOffset(ZoneOffset.UTC);
        for (State s : state(accountId)) {
            if (s.agreed()) {
                insert(accountId, s.type(), false, s.termsVersion() == null ? WITHDRAWN_VERSION : s.termsVersion(), at);
            }
        }
    }

    /** 출입증은 맞는데 계정이 없거나 탈퇴함 → 401 AUTH_EXPIRED(앱은 다시 로그인). */
    private void requireActive(String accountId, String lock) {
        String status = db.sql("SELECT status FROM account WHERE id = :a" + lock)
                .param("a", accountId).query(String.class).optional().orElse(null);
        if (!"ACTIVE".equals(status)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_EXPIRED", "token missing or invalid", null);
        }
    }

    private void insert(String accountId, ConsentType type, boolean agreed, String termsVersion, OffsetDateTime at) {
        db.sql("""
                INSERT INTO consent_event (account_id, kind, agreed, terms_version, decided_at)
                VALUES (:a, :k, :agreed, :v, :at)""")
                .param("a", accountId).param("k", type.name()).param("agreed", agreed)
                .param("v", termsVersion).param("at", at).update();
    }

    private List<State> state(String accountId) {
        Map<ConsentType, State> chosen = latest(accountId);
        return Stream.of(ConsentType.values())
                .map(t -> chosen.getOrDefault(t, new State(t, t.byDefault, null, null)))
                .toList();
    }

    private Map<ConsentType, State> latest(String accountId) {
        Map<ConsentType, State> found = new EnumMap<>(ConsentType.class);
        db.sql("""
                SELECT DISTINCT ON (kind) kind, agreed, terms_version, decided_at
                FROM consent_event WHERE account_id = :a AND kind IN (:kinds) ORDER BY kind, id DESC""")
                .param("a", accountId)
                .param("kinds", Stream.of(ConsentType.values()).map(Enum::name).toList())
                .query((rs, i) -> new State(ConsentType.valueOf(rs.getString(1)), rs.getBoolean(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class).toInstant()))
                .list().forEach(s -> found.put(s.type(), s));
        return found;
    }
}
