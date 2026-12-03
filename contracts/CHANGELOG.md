# 계약 바뀐 기록

> 계약을 바꾸는 PR은 이 파일에 한 줄 더하고, 표의 승인자가 PR을 승인해야 머지해요.
> 깨지는 변경(칸 삭제 · 이름 변경 · 타입 변경 · 선택 → 필수)은 `/v2`로 새로 열어요.

| 계약 | 판 | 날짜 | 바뀐 것 | 쓴 사람 | 승인 |
|---|---|---|---|---|---|
| C1 앱 ↔ 서버 | 0.4.0 | 2026-12-03 | 첫 계약 파일(API 명세 v0.3 2절에서 옮김). 아래 「v0.3에서 바뀐 점」 | 김우석 | 송석주 (대기) |
| C2 서버 ↔ AI | 0.1.0 | 2026-12-03 | 첫 계약 파일(API 명세 v0.3 3절 + AI-02 v1.0). 아래 「C2 0.1.0」 | 김우석 | 박준우 (대기) |

## C1 0.4.0: v0.3에서 바뀐 점 (석주님 리뷰 때 이것만 보시면 돼요)
1. **`POST /v1/guide/end` 새로**(로드맵 C1 「끝」): `endType` = `COMPLETED` · `USER_STOP` · `LEFT_APP` · `OUT_OF_SCOPE`. 여러 번 불러도 같은 결과(이미 끝난 세션도 200 + `alreadyEnded: true`)
2. **feedback `result`에서 `COMPLETED` · `CANCELLED` 뺌** → `end`로 옮김(한 단계 결과와 안내 끝을 나눔)
3. **결제 완료 화면 = `DONE`**(로드맵 구간 4). 「예매」 · 로그인 · 인증 · 결제 화면 = `STOP` + `RISK_SCREEN`이고 **세션은 이어짐**: 화면이 바뀌면 폰이 다시 `next`. v0.3 예시는 「예매」 앞을 `DONE`으로 했었음
4. **`STOP`은 `reason`으로 이어짐 / 끝을 가름**: `RISK_SCREEN`이면 이어짐, `OUT_OF_SCOPE`이면 끝(`end`)
5. **WAIT 뒤 동작 명시**: 응답에 `retryAfterMs`(처음 값 3000) 새 칸 → 폰은 그 뒤 같은 화면을 `stuck: WAITING`으로 다시 물음. 서버는 `WAITING`에 새 AI 호출을 만들지 않고 진행 중인 호출 답만 확인. v0.3 예시의 「폰은 다시 보내지 않아요」는 틀린 문장이었음
6. **`reason` 2개 더함**: `AI_BUSY`(AI 동시 호출 한도가 꽉 참, 실패 처리 F12 → `WAIT`) · `USER_CANCELLED`(말로 그만두기 → `DONE`)
7. **조건부 필수**를 계약에 적음: `ASK`면 `ask`, `OPEN_APP`이면 `app`, `WAIT`이면 `reason` · `retryAfterMs`, `STOP` · `PICK_BY_USER`면 `reason`, `GUIDE`면 `target` 또는 `scroll`, 비밀번호 칸이면 `text`는 null
8. **모르는 칸은 무시** 규칙을 적음 → 칸을 더하는 건 깨지는 변경이 아님
9. 지도 내려받기(`GET /v1/maps/{package}`)는 **C3(12/4)**로 옮김. 헬스 체크는 인프라 쪽이라 뺌

## C2 0.1.0: v0.3 3절 · AI-02 v1.0에서 바뀐 점 (준우님 리뷰 때 이것만 보시면 돼요)
1. **의도 파악(`/ai/v1/intent`)은 AI-02 v1.0 입력 · 출력을 그대로** 옮김. 뜻 · 규칙은 AI-02 문서가 원본. 조건부 필수(ready면 confirm · missing 비어 있음, clarify면 clarify, cancel이면 goal null, phase별 goal · asked · step)를 계약에 적음
2. **JSON 키를 `snake_case`로 통일**(AI-02와 같게). v0.3의 칸 고르기 `requestId` · `expectNext`는 → 요청 번호는 헤더로, `expect_next`로 바꿈 ⚠ 우석님 · 준우님 확인
3. **요청 헤더 3개**: `X-Trace-Id`(폰 요청부터 이어짐) · `X-Request-Id`(AI 호출마다) · **`X-Timeout-Ms`(이 호출에 쓸 수 있는 최대 시간, 넘으면 504)**: 시도당 시간을 서버가 정해 줌(실패 처리 A4)
4. **AI-02 미확정 17 답**: 실패하면 AI 서비스가 `error` 객체(`code` · `message` · `retryable` · `retry_after_ms` · `upstream_status`) + `meta`를 4xx · 5xx로 돌려줌. 코드 10개는 실패 처리 F1 ~ F12와 짝
5. **AI 서비스는 다시 하지 않음**(Anthropic SDK `max_retries=0`). 다시 할지는 서버 한 곳에서 ⚠ AI 파트 확인(A4)
6. `retry_hint`(SCHEMA_INVALID 뒤 다시 할 때 「앞 답이 틀렸어요」 이유) 칸 새로
7. 칸 고르기 `action`에 따라 필수: `TAP`이면 `pick` 숫자, `SCROLL`이면 `scroll`. v0.3의 `NO_CANDIDATE` 오류는 뺌(후보 0개는 서버가 안 보냄 · 모르면 `UNKNOWN`)
8. `meta`에 `model` · `prompt_version` 선택 칸(같은 입력 같은 출력 확인 · 모델 비교용)
9. **`out_of_scope.reason` 값 5개는 제안**(`unsupported_app` · `unsupported_task` · `payment_or_auth` · `device_setting` · `one_at_a_time`): AI-02 미확정 2 · 12/4 ADR 지원 앱 카테고리에서 확정
10. `goal.version`은 null 허용(AI-02 미확정 10이 정해질 때까지)
11. (12/3 고침) 기준 문서를 **AI-02 v1.0**(준우님 12/2 #필기방)으로 바꿈. v0.4와 입출력 칸 · 규칙 · 예시는 같고 판 번호 · 「가안 → 초안」만 다름(글자 비교로 확인)
