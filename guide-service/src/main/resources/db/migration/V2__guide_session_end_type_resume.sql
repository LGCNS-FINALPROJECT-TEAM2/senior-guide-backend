-- (12/18 통합 뒤) end_type 16 → 32자: USER_REPORTED_DONE(18자, C1 0.16.0) 등 (우진님 12/17)
ALTER TABLE guide_session ALTER COLUMN end_type TYPE VARCHAR(32);
-- 안내 중에 목표를 바꾸면 확인을 받는 동안 바꾸기 전 목표를 잠깐 둔다(「아니요」면 되돌리고 이어 감). 확인이 끝나면 비움
ALTER TABLE guide_session ADD COLUMN resume_goal JSONB;
