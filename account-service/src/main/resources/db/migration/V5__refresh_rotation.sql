-- 표 바꿔 주기 · 10초 유예 · 도난 감지 · 로그아웃(C1 /v1/auth/refresh · logout, WBS 5.9.1.1).
-- 세 칸 모두 옛 서버가 모르는 채 넣어도 되는 모양(기본값 · NULL 허용)이라 서버만 앞 버전으로 되돌려도 가입 · 로그인이 된다.
ALTER TABLE refresh_token
    ADD COLUMN session_id   UUID NOT NULL DEFAULT gen_random_uuid(),  -- 로그인 한 번 = 세션 하나. 바꿔 준 표는 같은 값을 이어받음. 이미 있던 표는 하나씩 따로
    ADD COLUMN revoked_at   TIMESTAMPTZ,                              -- 로그아웃 · 도난으로 끊은 시각
    ADD COLUMN reply_cipher BYTEA;                                    -- 바꿔 줄 때 준 답(새 표 쌍)을 암호화한 것. 유예가 끝나면 비움
CREATE INDEX refresh_token_session ON refresh_token (session_id);
CREATE INDEX refresh_token_reply ON refresh_token (used_at) WHERE reply_cipher IS NOT NULL;
