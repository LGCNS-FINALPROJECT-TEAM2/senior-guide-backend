-- 안내 세션 원본 (세션 원본 = DB 결정). 화면 글자 · 좌표 · 말 원문은 넣지 않는다.
CREATE TABLE guide_session (
    id               VARCHAR(64)  PRIMARY KEY,
    account_id       VARCHAR(64)  NOT NULL,
    -- idle(목표 없음) · clarifying(되묻는 중) · confirming(시작 전 확인 기다림) · guiding(안내 중)
    phase            VARCHAR(16)  NOT NULL,
    -- 서버가 이해한 목표(C2 Goal: package · version · task · slots). 민감 값 없음
    goal             JSONB,
    -- clarifying일 때 직전 되묻기 대상(C2 asked)
    asked            VARCHAR(64),
    clarify_count    INTEGER      NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    ended_at         TIMESTAMPTZ,
    end_type         VARCHAR(16)
);

CREATE INDEX guide_session_account_idx ON guide_session (account_id);
