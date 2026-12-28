-- 동의 기록(C1 /v1/account/consents, PLT-17, WBS 5.2.2.4). 켬 · 끔이나 문구 판이 바뀔 때마다 한 줄씩 쌓고 고치거나 지우지 않는다.
CREATE TABLE consent_event (
    id            BIGSERIAL   PRIMARY KEY,          -- 가장 큰 번호가 지금 값(계정 줄을 잠그고 써서 순서가 맞음)
    account_id    VARCHAR(64) NOT NULL REFERENCES account (id),
    kind          VARCHAR(32) NOT NULL,             -- C1 ConsentType. 모르는 값은 API가 400으로 막음
    agreed        BOOLEAN     NOT NULL,
    terms_version VARCHAR(32) NOT NULL,             -- 어르신이 본 동의 문구의 판
    decided_at    TIMESTAMPTZ NOT NULL
);
CREATE INDEX consent_event_latest ON consent_event (account_id, kind, id DESC);

-- 개발 DB에 시험용 표(옛 dev/spring/seed-dev-consent.sh가 만든 consent)가 있으면 계정과 동의를 옮긴다. 새 DB는 건너뜀.
DO $$
BEGIN
    IF to_regclass('account.consent') IS NOT NULL THEN
        INSERT INTO account (id, status, created_at)
        SELECT account_id, 'ACTIVE', min(agreed_at) FROM consent GROUP BY account_id
        ON CONFLICT (id) DO NOTHING;
        INSERT INTO consent_event (account_id, kind, agreed, terms_version, decided_at)
        SELECT account_id, kind, withdrawn_at IS NULL, version, coalesce(withdrawn_at, agreed_at)
        FROM consent ORDER BY agreed_at, id;
    END IF;
END $$;

-- 안내 서비스가 AI를 부르기 전마다 읽는 뷰(D14). 이름과 칸은 바꾸지 않는다. 한 번도 안 고른 항목은 줄이 없다.
CREATE OR REPLACE VIEW consent_current AS
SELECT DISTINCT ON (account_id, kind) account_id, kind, agreed AS active
FROM consent_event
ORDER BY account_id, kind, id DESC;

DROP TABLE IF EXISTS consent;

-- 안내 DB 역할은 뷰만 읽는다. 역할이 없으면 여기서 멈춘다(그냥 지나가면 모든 안내가 503이 됨).
GRANT USAGE ON SCHEMA account TO dotori_guide;
GRANT SELECT ON consent_current TO dotori_guide;
