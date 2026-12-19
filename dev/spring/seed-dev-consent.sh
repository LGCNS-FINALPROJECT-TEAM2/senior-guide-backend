#!/bin/sh
# 개발용만: 계정 서비스가 아직 동의 표를 만들지 않아, 안내가 읽는 동의 뷰(D14 account.consent_current)와
# 시험 계정 하나의 외부 AI 동의를 넣는다. 계정 서비스의 동의 마이그레이션이 들어오면 이 파일을 지운다.
# 새 DB 볼륨에서 한 번만 돈다(docker-entrypoint-initdb.d). 시험 계정 번호 = DEV_ACCOUNT_ID(기본 acc_dev_1)
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv dev_account DEV_ACCOUNT_ID

BEGIN;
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
ALTER TABLE account.consent OWNER TO dotori_account;
ALTER VIEW account.consent_current OWNER TO dotori_account;
GRANT USAGE ON SCHEMA account TO dotori_guide;
GRANT SELECT ON account.consent_current TO dotori_guide;
INSERT INTO account.consent (account_id, kind, version, agreed_at)
VALUES (:'dev_account', 'AI_OVERSEAS_TRANSFER', 'dev', now());
COMMIT;
SQL
