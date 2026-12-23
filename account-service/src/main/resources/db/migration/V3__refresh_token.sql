-- 새로 받기 표(C1 AuthTokenResponse.refreshToken). 원문은 두지 않고 HMAC만(DB설계 v0.2 3-1 refresh_token, 12/22 우석님 확정).
-- 이번(WBS 5.2.1.2)은 발급 · 저장만. 바꿔 주기 · 10초 유예 · 도난 감지(/v1/auth/refresh)는 WBS 5.9.1.1에서 used_at을 쓴다.
CREATE TABLE refresh_token (
    id          BIGSERIAL   PRIMARY KEY,
    account_id  VARCHAR(64) NOT NULL REFERENCES account (id),
    token_hash  CHAR(64)    NOT NULL UNIQUE,      -- 표의 HMAC(refresh| 접두)
    created_at  TIMESTAMPTZ NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,             -- 발급 + 30일
    used_at     TIMESTAMPTZ                       -- /refresh에 쓴 시각(5.9.1.1)
);
CREATE INDEX refresh_token_account ON refresh_token (account_id);
CREATE INDEX refresh_token_expires ON refresh_token (expires_at);
