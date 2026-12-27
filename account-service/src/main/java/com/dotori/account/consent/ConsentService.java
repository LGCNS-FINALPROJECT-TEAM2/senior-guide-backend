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
import org.springframework.transaction.annotation.Transactional;

/**
 * 동의 저장 · 조회(C1 /v1/account/consents, PLT-17). 지금 값 = consent_event에서 항목마다 가장 나중 줄.
 *
 * <p>저장은 계정 줄을 잠그고(FOR UPDATE) 지금 값과 비교해 달라진 항목만 한 줄 더한다.
 * 그래서 앱이 답을 못 받아 같은 요청을 다시 보내도 줄과 시각이 그대로고, 여러 항목 중 일부만 저장되는 일도 없다.
 * 안내 서비스는 같은 DB의 뷰(consent_current)를 AI를 부르기 전마다 읽어, 저장이 끝나면 다음 요청부터 바뀐 값이 쓰인다.
 */
@Service
class ConsentService {

    /** C1 ConsentState의 한 항목. 한 번도 안 골랐으면 termsVersion · updatedAt이 null. */
    record State(ConsentType type, boolean agreed, String termsVersion, Instant updatedAt) {}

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
            db.sql("""
                    INSERT INTO consent_event (account_id, kind, agreed, terms_version, decided_at)
                    VALUES (:a, :k, :agreed, :v, :at)""")
                    .param("a", accountId).param("k", c.type().name()).param("agreed", c.agreed())
                    .param("v", c.termsVersion()).param("at", at).update();
        }
        return state(accountId);
    }

    /** 출입증은 맞는데 계정이 없거나 탈퇴함 → 401 AUTH_EXPIRED(앱은 다시 로그인). */
    private void requireActive(String accountId, String lock) {
        String status = db.sql("SELECT status FROM account WHERE id = :a" + lock)
                .param("a", accountId).query(String.class).optional().orElse(null);
        if (!"ACTIVE".equals(status)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_EXPIRED", "token missing or invalid", null);
        }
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
