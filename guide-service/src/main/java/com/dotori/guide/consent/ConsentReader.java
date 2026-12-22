package com.dotori.guide.consent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * AI를 부르기 직전에 DB의 최신 외부 AI 전송 동의를 읽는다(PLT-45 · ADR-15).
 * 출입증 안의 값은 믿지 않는다. 읽지 못하거나 행이 없으면 「동의 없음」으로 보고 외부 AI를 부르지 않는다.
 */
@Component
public class ConsentReader {

    private static final Logger log = LoggerFactory.getLogger(ConsentReader.class);
    private static final String SQL =
            "SELECT active FROM account.consent_current WHERE account_id = ? AND kind = ?";

    private final JdbcTemplate jdbc;
    private final String aiKind;

    ConsentReader(JdbcTemplate jdbc, @Value("${dotori.consent.ai-kind}") String aiKind) {
        this.jdbc = jdbc;
        this.aiKind = aiKind;
    }

    public boolean externalAiAllowed(String accountId) {
        try {
            var rows = jdbc.queryForList(SQL, Boolean.class, accountId, aiKind);
            return !rows.isEmpty() && Boolean.TRUE.equals(rows.get(0));
        } catch (RuntimeException e) {
            log.warn("consent read failed, external_ai=false: {}", e.getClass().getSimpleName());
            return false;
        }
    }
}
