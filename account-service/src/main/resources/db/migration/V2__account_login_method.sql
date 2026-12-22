-- C1b 휴대폰 가입 · 로그인(C1 0.13.0 ~ 0.15.4 /v1/auth/phone/signup · login). 표 모양은 DB설계 v0.2 3-1(account · login_method).
-- 같은 번호로 계정 두 개가 생기지 않게 하는 마지막 벽 = login_method UNIQUE(type, subject).
-- 휴대폰은 subject에 번호 원문 대신 phone_key(V1과 같은 HMAC 64자)를 넣는다(SER-013).

-- 사람 한 명. 출입증 안에 이 id. DB설계 v0.2는 bigint인데 C1 예시(acc_…) · 안내 서비스(VARCHAR 64)에 맞춰 글자로
CREATE TABLE account (
    id          VARCHAR(64) PRIMARY KEY,           -- acc_ + 무작위
    status      VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'DELETED')),
    created_at  TIMESTAMPTZ NOT NULL,
    deleted_at  TIMESTAMPTZ
);

-- 계정에 붙은 로그인 방법. 탈퇴하면 이 줄을 지운다(DB설계 4절) → 같은 번호로 다시 가입하면 새 계정(C1 signup [안])
CREATE TABLE login_method (
    id            BIGSERIAL   PRIMARY KEY,
    account_id    VARCHAR(64) NOT NULL REFERENCES account (id),
    type          VARCHAR(16) NOT NULL CHECK (type IN ('KAKAO', 'NAVER', 'GOOGLE', 'PHONE')),
    subject       VARCHAR(255) NOT NULL,            -- PHONE이면 phone_key, 간편 로그인이면 그 회사 회원 번호
    created_at    TIMESTAMPTZ NOT NULL,
    last_used_at  TIMESTAMPTZ,
    CONSTRAINT login_method_once UNIQUE (type, subject)
);
CREATE INDEX login_method_account ON login_method (account_id);
