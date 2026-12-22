package com.dotori.guide.consent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * AI를 부르기 직전에 DB의 최신 외부 AI 전송 동의를 읽는다(PLT-45 · ADR-15).
 * 출입증 안의 값은 믿지 않는다. 행이 없으면 「동의 없음」(→ STOP NO_AI_CONSENT).
 * 읽지 못하면(DB 오류 · 시간 초과) 「동의 꺼짐」과 섞지 않으려고 예외를 그대로 올려 503 SERVER_BUSY + Retry-After가 되게 한다
 * (세션은 그대로, 앱은 같은 requestId로 잠시 뒤 다시, 설정 화면으로 보내지 않음. 우진님 12/22 · C1 0.17.1).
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
        } catch (DataAccessException e) {
            log.warn("consent read failed, answering SERVER_BUSY: {}", e.getClass().getSimpleName());
            throw e;
        } catch (RuntimeException e) {
            log.warn("consent read failed, answering SERVER_BUSY: {}", e.getClass().getSimpleName());
            throw new DataAccessResourceFailureException("consent read failed", e);
        }
    }
}
