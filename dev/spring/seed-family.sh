#!/bin/sh
# 가족 시험 계정(WBS 5.2.2.2). 계정 서비스가 한 번 떠서 동의 표(V4)가 생긴 뒤 postgres 컨테이너에서 실행한다.
#   accounts 5     계정 acc_family_01 ~ 05를 만든다. 동의는 넣지 않는다
#   consent 1 2 5  외부 AI 전송에 실제로 동의한 가족만 동의를 켠다
#   close          시험 뒤 모든 가족 계정의 동의를 끈다(토큰이 남아 있어도 AI를 부르지 않음)
# 다시 실행해도 같은 줄이 늘지 않는다. 계정 번호는 FamilyTokenTool과 같다.
set -eu

usage() {
    echo "usage: seed-family.sh accounts COUNT | consent NUMBER... | close" >&2
    exit 2
}

number() {
    case "$1" in
        [1-9] | 1[0-9] | 20) ;;
        *) echo "number must be 1 to 20: $1" >&2; exit 2 ;;
    esac
}

mode=${1:-}
[ -n "$mode" ] || usage
shift
count=0
numbers=
case "$mode" in
    accounts)
        [ $# -eq 1 ] || usage
        number "$1"
        count=$1
        ;;
    consent)
        [ $# -ge 1 ] || usage
        for n in "$@"; do
            number "$n"
            numbers="$numbers,$n"
        done
        ;;
    close) [ $# -eq 0 ] || usage ;;
    *) usage ;;
esac

psql -q -v ON_ERROR_STOP=1 -v mode="$mode" -v count="$count" -v numbers="{${numbers#,}}" \
    --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
SELECT :'mode' = 'accounts' AS is_accounts, :'mode' = 'consent' AS is_consent, :'mode' = 'close' AS is_close \gset
BEGIN;
SET LOCAL ROLE dotori_account;
\if :is_accounts
INSERT INTO account.account (id, status, created_at)
SELECT 'acc_family_' || lpad(n::text, 2, '0'), 'ACTIVE', now() FROM generate_series(1, :count) n
ON CONFLICT (id) DO NOTHING;
\endif
\if :is_consent
-- 만들지 않은 계정 번호가 섞이면 외래 키 오류로 전체가 취소된다.
INSERT INTO account.consent_event (account_id, kind, agreed, terms_version, decided_at)
SELECT id, 'AI_OVERSEAS_TRANSFER', true, 'family-test', now()
FROM (SELECT DISTINCT 'acc_family_' || lpad(n::text, 2, '0') AS id FROM unnest(:'numbers'::int[]) n) f
WHERE NOT EXISTS (SELECT FROM account.consent_current c
                  WHERE c.account_id = f.id AND c.kind = 'AI_OVERSEAS_TRANSFER' AND c.active);
\endif
\if :is_close
INSERT INTO account.consent_event (account_id, kind, agreed, terms_version, decided_at)
SELECT account_id, kind, false, 'family-test', now()
FROM account.consent_current
WHERE account_id ~ '^acc_family_[0-9]{2}$' AND active;
\endif
COMMIT;
SELECT a.id AS account, coalesce(c.active, false) AS ai_consent
FROM account.account a
LEFT JOIN account.consent_current c ON c.account_id = a.id AND c.kind = 'AI_OVERSEAS_TRANSFER'
WHERE a.id ~ '^acc_family_[0-9]{2}$' ORDER BY a.id;
SQL
