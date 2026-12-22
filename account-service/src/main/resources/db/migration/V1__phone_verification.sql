-- C1a 휴대폰 인증번호(C1 0.13.0 ~ /v1/auth/phone/code · verify, C4 phone_code).
-- 휴대폰 번호 · 인증번호 · 표의 원문은 어디에도 저장하지 않는다(SER-013).
-- phone_key · code_hash · token_hash = 비밀 열쇠를 섞은 해시(HMAC-SHA256)의 16진수 64자.

-- 보낸 인증번호 하나 = 한 줄. 같은 번호로 새로 받으면 앞 줄은 closed_at을 채워 못 쓰게 한다.
CREATE TABLE phone_code (
    verify_id   VARCHAR(64) PRIMARY KEY,          -- 앱에 주는 번호(vfy_ + 무작위)
    phone_key   CHAR(64)    NOT NULL,             -- 휴대폰 번호의 HMAC
    code_hash   CHAR(64)    NOT NULL,             -- verify_id + 인증번호의 HMAC
    expires_at  TIMESTAMPTZ NOT NULL,             -- 보낸 시각 + 10분
    closed_at   TIMESTAMPTZ,                      -- 맞힘 · 새 번호로 바뀜 · 막힘 중 하나로 끝난 시각
    created_at  TIMESTAMPTZ NOT NULL
);
CREATE INDEX phone_code_open_by_phone ON phone_code (phone_key) WHERE closed_at IS NULL;
CREATE INDEX phone_code_expires ON phone_code (expires_at);

-- 휴대폰 번호별 한도와 막힘. 번호 하나 = 한 줄. 서버 여러 대가 이 줄을 잠그고(FOR UPDATE) 같이 본다.
CREATE TABLE phone_guard (
    phone_key     CHAR(64)    PRIMARY KEY,
    wrong_count   INT         NOT NULL DEFAULT 0, -- 연달아 틀린 수. 맞히면 0
    blocked_until TIMESTAMPTZ,                    -- 5번 틀리면 지금 + 10분
    last_sent_at  TIMESTAMPTZ,                    -- 60초에 1번 판단
    sent_day      DATE,                           -- 한국 날짜 기준 오늘
    sent_today    INT         NOT NULL DEFAULT 0  -- 그날 보낸 수(하루 5통)
);

-- 번호 확인 표(phoneVerifyToken). 상태는 C1b 가입 · 로그인이 바꾼다(C1 PhoneVerifyResult 예외 규칙).
CREATE TABLE phone_verify_token (
    token_hash  CHAR(64)    PRIMARY KEY,
    phone_key   CHAR(64)    NOT NULL,
    state       VARCHAR(16) NOT NULL CHECK (state IN ('NEW', 'SIGNUP_USED', 'LOGIN_USED')),
    expires_at  TIMESTAMPTZ NOT NULL,             -- 발급 + 5분
    created_at  TIMESTAMPTZ NOT NULL
);
CREATE INDEX phone_verify_token_expires ON phone_verify_token (expires_at);
