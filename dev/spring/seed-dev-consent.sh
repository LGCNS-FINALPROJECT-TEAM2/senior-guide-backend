#!/bin/sh
# 개발용만: 시험 계정(DEV_ACCOUNT_ID, 기본 acc_dev_1)과 외부 AI 동의를 넣는다. 계정 서비스가 한 번 떠서 표(V4)가 생긴 뒤에 실행한다.
# 이미 고른 적이 있는 계정은 건드리지 않는다(꺼 둔 동의를 다시 켜지 않음).
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv dev_account DEV_ACCOUNT_ID

BEGIN;
SET LOCAL ROLE dotori_account;
INSERT INTO account.account (id, status, created_at) VALUES (:'dev_account', 'ACTIVE', now())
ON CONFLICT (id) DO NOTHING;
INSERT INTO account.consent_event (account_id, kind, agreed, terms_version, decided_at)
SELECT :'dev_account', 'AI_OVERSEAS_TRANSFER', true, 'dev', now()
WHERE NOT EXISTS (
    SELECT FROM account.consent_event WHERE account_id = :'dev_account' AND kind = 'AI_OVERSEAS_TRANSFER'
);
COMMIT;
SQL
