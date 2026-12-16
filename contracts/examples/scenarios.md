# 확인 장면 11개 (C1 · C2 예시를 이어서 읽는 순서)

> 예시 파일 하나하나는 `manifest.json`에 있어요. 여기는 **장면 하나를 C1(폰 ↔ 서버) · C2(서버 ↔ AI) 예시로 어떻게 따라가는지**만 적어요.
> 「서버 시험」 칸은 12/7 뒤 서버 코드에 넣을 시험(가짜 AI로)이에요. 지금은 예시 검사(`check_examples.py` · `check_semantics.py`)까지만 돌아요.

| # | 장면 | C1 예시 (`korail/`) | C2 예시 (`korail-ai/`) | 서버 시험 (12/7 뒤) |
|---|---|---|---|---|
| 1 | 처음 말하기 → 시작 전 확인 → 「네」 → 앱 열기 | `ok02` → `ok03` | `ok01`(처음이라 `changes: []`) | 「네」 버튼은 AI 호출 0번 |
| 2 | 한 번에 두 가지 일 → 하나만 하고 나머지는 알림 | (`ok02`와 같은 흐름 + `notices`) | `ok09`(`one_at_a_time`, 다른 앱으로 저절로 안 바꿈) | 알림이 있어도 `status`는 그대로 |
| 3 | 되묻기 → 대답으로 빠진 칸 채움 | `ok11`의 앞 단계 | `ok10`(`kind: new`, `changes`에 `add` 하나) | `clarify.about` ∈ `missing`이 아니면 형식 오류 처리 |
| 4 | 안내 중 바꾸기 (값 있음 / 값 없음) | — | `ok04`(`set` + `before`) · `ok07`(새 값 없음 → `clarify`, `changes: []`) | `changes` ≠ 실제 차이면 `SCHEMA_INVALID`처럼 다시 1번 |
| 5 | 안내 밖 요청 — 단계별 | idle `fail05`(STOP) · 되묻는 중 `ok11`(ASK + 알림) · 안내 중 `ok10`(GUIDE + 알림) | idle `ok06` · 안내 중 `ok08`(goal 그대로) | 안내 중엔 세션 목표 · 단계가 안 바뀜 · **`kind: new`여도 `status: out_of_scope`를 먼저 봐서 목표 교체로 안 읽음** |
| 6 | 해석이 늦음 → WAIT → 다시 묻기 → 결과 / 포기 | `fail09` → `fail10` · 또는 `fail11` | — | **`WAITING`을 여러 번 보내도 AI 호출 수가 늘지 않음** · 15초 마감은 첫 요청부터 · 마감 전에 끝난 결과는 늦게 물어도 줌 |
| 7 | AI 서비스 내부 오류 | `fail11`(ASK + `AI_RETRY_EXHAUSTED`) | `fail07`(500 `INTERNAL_ERROR`, 토큰 null) | `INTERNAL_ERROR`는 다시 안 부름 + 경보. `UPSTREAM_ERROR`와 구분 |
| 8 | [그만] → 안내 끝 | `ok12`(`USER_STOP`) | — | 진행 중 AI 작업 취소 · 그 뒤 온 결과 버림 · 같은 세션 `intent`는 404 |
| 9 | 받는 사람 목록 바꾸기 (카톡 사진) | — | `kakao-list-ai/` `ok01`(하나 추가) · `ok02`(둘 추가) · `ok03`(빼고 더하기) | 목록 slot은 항목마다 `add` · `remove`, 전체 `set`은 형식 오류처럼 다시 1번 |
| 10 | 확인 뒤 짚기 (예매 · 결제) | 예매 `ok07`(CONFIRM, 지도) → `ok14`(네 → GUIDE) · (0.14.0 민감 화면) 로그인 `ok15` · 결제 `ok16` · 지문 `ok20` = STOP SENSITIVE_SCREEN(기다림) → 어르신이 마치면 `ok08`(DONE) / 예매 금액 바뀜 `fail12`(CONFIRM_CHANGED) · 예매 아니요 `fail13`(USER_DECLINED) · 보안 화면 `fail14`(RISK_SCREEN) | — | **source MAP · AI 모두 짚기 단계 검사** · 「네」 뒤 대상 칸 · 금액 · 받는 사람 · 화면 지문이 같을 때만 GUIDE · `confirmId` 한 번만 · 2분 지나면 다시 CONFIRM |
| 11 | 카카오 로그인 · 출입증 만료 | `ok01`(kakao) · `fail06`(401) → `ok13`(refresh, 같은 requestId로 다시) · `fail15` · `fail16`(카카오부터 다시) | — | refresh 토큰은 한 번만 씀(옛것 재사용 → 401 REFRESH_INVALID) · 카카오 토큰 저장 · 로그 안 함 |

## 일부러 틀린 예시 (검사가 잡아야 통과)
| 파일 | 무엇이 틀렸나 | 누가 잡나 |
|---|---|---|
| `korail/bad01` | `WAITING`인데 `utteranceId` 없음 | `check_examples.py`(모양) |
| `korail/bad04` | `CONFIRM`인데 `confirm` 없음 | 모양 |
| `korail/bad05` | `filled`를 보낸 입력 칸에 `text` 값도 보냄 | 모양 |
| `korail-ai/bad01` | `set`인데 `before` 없음 | 모양 |
| `korail-ai/bad02` | `out_of_scope.reason`에 알림 전용 `one_at_a_time` | 모양 |
| `korail-ai/bad03` | `TAP`인데 `scroll` 객체 | 모양 |
| `korail-ai/bad04` | 안내 중 안내 밖인데 `goal`을 지움 | `check_semantics.py`(뜻) S3 |
| `korail-ai/bad05` | 후보에 없는 번호를 고름 | 뜻 S7 |
| `korail-ai/bad06` | `clarify.about`이 `missing`에 없음 | 뜻 S1 |
| `korail-ai/bad07` | `changes.before`가 입력 `goal`과 다름 | 뜻 S5 |
| `korail-ai/bad08` | 한 값 slot(`passengers`)에 서로 다른 `set` 두 개 | 뜻 S5 |
| `korail-ai/bad09` | 새 값 없는 `modify` + `clarify`인데 되묻는 `date`를 지움(+ `remove`) | 뜻 S8 |
| `kakao-list-ai/bad01` | 목록 slot을 통째로 `set` | 뜻 S5 |
| `kakao-list-ai/bad02` | 틀린 `add`(딸) 뒤에 맞는 `add`(아들) | 뜻 S5 |
| `kakao-list-ai/bad03` | `add` · `remove`가 서로 지워져 실제 차이를 설명 못 함 | 뜻 S5 |
