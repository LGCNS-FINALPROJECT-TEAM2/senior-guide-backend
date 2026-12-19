-- 시험용 account 스키마: 동의 뷰(D14)만. 진짜 표는 계정 서비스 몫
CREATE SCHEMA IF NOT EXISTS account;
CREATE TABLE account.consent (
    id           BIGSERIAL PRIMARY KEY,
    account_id   VARCHAR(64) NOT NULL,
    kind         VARCHAR(32) NOT NULL,
    version      VARCHAR(16) NOT NULL,
    agreed_at    TIMESTAMPTZ NOT NULL,
    withdrawn_at TIMESTAMPTZ
);
CREATE VIEW account.consent_current AS
SELECT DISTINCT ON (account_id, kind) account_id, kind, (withdrawn_at IS NULL) AS active
FROM account.consent
ORDER BY account_id, kind, agreed_at DESC, id DESC;
INSERT INTO account.consent (account_id, kind, version, agreed_at)
VALUES ('acc_test_1', 'AI_OVERSEAS_TRANSFER', 'v1', now());
