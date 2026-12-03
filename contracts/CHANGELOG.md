# 계약 바뀐 기록

> 계약을 바꾸는 PR은 이 파일에 한 줄 더하고, 표의 승인자가 PR을 승인해야 머지해요.
> 깨지는 변경(칸 삭제 · 이름 변경 · 타입 변경 · 선택 → 필수)은 `/v2`로 새로 열어요.

| 계약 | 판 | 날짜 | 바뀐 것 | 쓴 사람 | 승인 |
|---|---|---|---|---|---|
| C2 서버 ↔ AI | 0.2.2 | 2026-12-03 | 준우님 PR #9 3차 리뷰 1: 새 값 없는 modify + clarify에서 되묻는 slot 보존 뜻 검사 S8(모양은 그대로). 아래 「C2 0.2.2 · C1 0.6.1」 | 김우석 | 박준우 (대기) |
| C1 앱 ↔ 서버 | 0.6.1 | 2026-12-03 | 준우님 PR #9 3차 리뷰 2: GUIDE 설명을 next · intent로 나눔 · 재시도 「원인별」 지움(설명만). 아래 「C2 0.2.2 · C1 0.6.1」 | 김우석 | 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.6.0 | 2026-12-03 | 석주님 「C1 백엔드 협의사항」(12/3) 3 · 4번: GUIDE는 target · scroll 중 정확히 하나 · feedback `relatedRequestId`(필수) · 다시 보내기는 같은 requestId(서버가 중복 처리 안 함). 아래 「C1 0.6.0」 | 김우석 | 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.5.0 | 2026-12-03 | 준우님 PR #9 리뷰 반영: intent 다시 묻기 · 안내 밖 단계별 · 시간 정책 · end 뜻. 아래 「C1 0.5.0」 | 김우석 | 송석주 (대기) |
| C2 서버 ↔ AI | 0.2.1 | 2026-12-03 | 준우님 PR #9 2차 리뷰: 목록 slot 변경 검사 · 같은 slot 여러 변경 검사(모양은 그대로). 아래 「C2 0.2.1」 | 김우석 | 박준우 (대기) |
| C2 서버 ↔ AI | 0.2.0 | 2026-12-03 | 준우님 PR #9 리뷰 10개 반영. 아래 「C2 0.2.0」 | 김우석 | 박준우 (대기) |
| C1 앱 ↔ 서버 | 0.4.0 | 2026-12-03 | 첫 계약 파일(API 명세 v0.3 2절에서 옮김). 아래 「v0.3에서 바뀐 점」 | 김우석 | 송석주 (대기) |
| C2 서버 ↔ AI | 0.1.0 | 2026-12-03 | 첫 계약 파일(API 명세 v0.3 3절 + AI-02 v1.0). 아래 「C2 0.1.0」 | 김우석 | 박준우 (대기) |

## C2 0.2.2 · C1 0.6.1: 바뀐 점 (준우님 PR #9 3차 리뷰, 22d83ff 기준)
계약 모양(칸 · 타입 · 필수)은 둘 다 그대로예요. 뜻 검사 · 설명 · 예시만.
| # | 리뷰 | 고친 것 |
|---|---|---|
| 1 | 새 값 없는 변경 되묻기에서 기존 값을 지우는 응답이 통과함 | `check_semantics.py` **S8**: `modify` + `clarify`면 되묻는 slot(`missing`에 있고 입력 `goal`에 있던 slot)은 값 그대로 · 그 slot의 변경 내역 없음. goal 전체를 같게 강제하지 않아서 다른 slot이 실제로 바뀌고 하나만 되묻는 경우는 통과. 틀린 예시 `korail-ai/bad09`(date 지우고 `remove`) · 단위 시험 4개 더함(19개) · C2 `changes` 설명에 한 줄 |
| 2 | C1 GUIDE 설명 · 재시도 「원인별」 | 상태 표 `GUIDE`를 `next`(target · scroll 중 정확히 하나) / `intent`(안내 밖 말 뒤 이어 가기 신호, target · scroll 없이 `notices`)로 나눔. WAIT 뒤 동작 「원인별」 지우고 「원인과 관계없이 같은 작업 전체에서 최대 1번」(C2와 같음) |

## C1 0.6.0: 0.5.0에서 바뀐 점 (석주님 C1 협의사항 12/3)
1. **GUIDE면 값이 있는 `target` 또는 `scroll` 중 정확히 하나**(둘 다 null · 둘 다 값이면 틀림). 앞은 키만 있으면 null이어도 통과했음. 틀린 예시 `bad02`
2. **`feedback`에 `relatedRequestId`(필수)** = 결과를 알리는 안내(next)의 `requestId`. `requestId`는 feedback 자체 번호. `ok06` 고침(앞에서는 next의 번호를 그대로 썼음) · 틀린 예시 `bad03`
3. **다시 보내기 · 중복**: 응답을 못 받아 같은 요청을 다시 보내면 같은 `requestId`. 서버는 세션 동안 `sessionId` + `requestId`를 기억해 이미 답했으면 같은 답, 처리 중이면 WAIT. 새로 묻기는 새 `requestId`
4. (안 바꿈) 석주님 2번 「intent에서 WAIT 빼기」는 0.5.0의 `utteranceId` + `stuck: WAITING`로 이미 풂(snapshotId 없이 됨) → 석주님 확인 요청
5. (결정 대기) 석주님 1번 「민감 화면은 앱이 먼저 막고 세션 유지」는 짚기 정책(C4 `tap_policy`, PR #10)과 같이 정함

## C1 0.5.0: 0.4.0에서 바뀐 점 (준우님 리뷰 2 · 8 · 9번이 C1에 닿는 부분)
1. **intent에 `utteranceId`(필수)** — 어르신 발언 하나 = 판단 작업 하나. 폰이 발언마다 만듦. 응답에도 그대로 돌려줘서 폰이 지금 기다리는 발언이 아니면 표시 안 함
2. **intent도 `WAIT` 뒤 다시 묻기**: 요청 `stuck: WAITING`(같은 `utteranceId`, `input` 없어도 됨) · 응답 `WAIT`이면 `reason` + `retryAfterMs` 필수. 새 AI 호출 안 함
3. **intent 최종 실패 = `ASK` + `AI_RETRY_EXHAUSTED`**(「다시 한 번 말씀해 주세요」). `next`는 그대로 `PICK_BY_USER`
4. **시간 정책을 「작업」 기준으로**: 15초 전체 마감은 작업을 처음 받은 때부터, 다시 하기 · 자리 잡기 · `WAITING` 재조회 모두 포함. 마감 전에 끝난 결과는 늦게 물어도 줌, 화면이 바뀌거나 `end`면 버림. `AI_TIMEOUT` = 「폰을 일단 돌려보냄」(C2 `MODEL_TIMEOUT`과 다름)
5. **안내 밖 요청은 단계별**: 목표 없음 → `STOP` + `OUT_OF_SCOPE` / 되묻는 중 → 같은 질문 + `notices` / 안내 중 → `GUIDE`(target 없음) + `notices` → 폰은 지금 화면으로 `next` ⚠ **석주님 확인**(앱 동작이 바뀜)
6. **`notices` 칸 새로**(`reason` 5개 대문자 + 읽어 줄 `text`). `status`를 바꾸지 않음
7. **`end` 뜻**: 어떤 `endType`이든 진행 중 AI 작업 취소 · 늦은 결과 버림. **안내 끝 ≠ 예매 · 주문 취소**. 끝난 세션의 `intent` · `next`는 404
8. ⚠ `utteranceId` 필수는 0.4.0 기준으론 깨지는 변경이지만 **아직 머지 전 초안이라 `/v2` 없이** 판만 올림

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

## C2 0.2.1: 0.2.0에서 바뀐 점 (준우님 PR #9 2차 리뷰, fd870bc 기준)
계약 모양(칸 · 타입 · 필수)은 그대로예요. 설명 · 뜻 검사 · 예시만 바뀜.
| # | 리뷰 | 고친 것 |
|---|---|---|
| 1 | 목록 slot은 항목별 `add` · `remove` (AI-02 규칙 14) | `check_semantics.py` S5를 다시 짬: 목록 slot은 더한 항목 = 출력 − 입력, 뺀 항목 = 입력 − 출력(같은 항목 여러 개도 셈, `items` 같은 객체 항목도 비교) · 목록 전체 `set` 금지 · 없던 목록 slot은 빈 목록에서 항목마다 `add`. `Change` 설명에도 적음 |
| 2 | 같은 slot 변경을 덮어쓰지 않기 | slot별 변경을 모두 모아 검사(마지막 것만 보던 `got = {...}` 없앰). 한 값 slot은 변경 하나만 |
| 3 | 예시 · 시험 | 새 예시 묶음 `examples/kakao-list-ai/`(카톡 사진 보내기 `recipient`): 정상 3쌍(하나 추가 · 둘 추가 · 추가 + 삭제), 틀린 것 3(전체 `set` · 틀린 변경 뒤 맞는 변경 · 서로 지워지는 add · remove). `korail-ai/bad08`(한 값 slot에 서로 다른 `set` 두 개). 단위 시험 `tools/test_check_semantics.py` 15개 |
| 4 | 안내 중 안내 밖 `kind: new` 유지 | `/intent` 설명: 서버는 `kind`보다 `status: out_of_scope`를 먼저 보고 목표 · 단계 · 질문 · 진행 위치를 지킴 |
| 5 | meta 호출 1건 기준 동의 | 그대로(토큰 안 씀 = 0, 모름 = null). 준우님 AI-02 v1.1 · v1.2 임시 명세에 반영됨 — C2 기준 문서를 바꿀지는 파일 받은 뒤 |

## C2 0.2.0: 0.1.0에서 바뀐 점 (준우님 PR #9 리뷰 10개)
| # | 리뷰 | 고친 것 |
|---|---|---|
| 1 | slot 정책 | `book_ticket` 필수 `departure` · `arrival` · `date`, 선택 `time`(HH:MM) · `passengers`(1 이상 정수). 타입 검사는 `check_semantics.py` S6 |
| 2 | 안내 밖 단계별 | `/intent` 설명에 표: idle → STOP / clarifying → 같은 질문 + 알림 / guiding → 목표 그대로 + 알림. 세션 안 바꿈 · 대안 앱으로 저절로 안 바꿈. `payment_or_auth` = 「결제를 대신 해 달라」(결제 화면에 닿은 것과 다름) |
| 3 | 안내 밖 이유 · 알림 이유 | `OutOfScope.reason` 4개 / `Notice.reason` 5개(`one_at_a_time`은 알림 전용) 로 나눔 + 겹칠 때 우선순위 |
| 4 | `changes` op별 필수 | `add` → `value` · `set` → `value` + `before` · `remove` → `before` |
| 5 | 상태 검사 · 뜻 검사 · 책임 | phase별 입력 조건 · status별 출력 조건(ready + add/modify면 changes 1개 이상 등) · 「누구 잘못인가」 표 · 모양으로 못 잡는 규칙 S1 ~ S7은 `tools/check_semantics.py` |
| 6 | 오류 코드 | 10개 + **500 `INTERNAL_ERROR`**(AI 서비스 코드 예외, 다시 안 함). 모델 API 오류는 HTTP 숫자 + 내용으로 나눔(비용 한도 429 → `UPSTREAM_CONFIG`) |
| 7 | 재시도 · meta | 헤더 **`X-Job-Id`**(작업 하나, 다시 해도 같음) · **`X-Attempt`**. 서버의 모델 다시 부르기는 작업당 최대 1번, `AI_BUSY` 자리 잡기는 따로. `retryable`은 「해도 됨」이지 「하라」가 아님. **`meta`는 호출 1건 기준**(AI-02의 「다시 한 것까지 합산」을 바꿈 ⚠ 준우님 확인), 모르면 토큰 null |
| 8 | 시간 정책 | 「시간」 표: 작업 15초 마감(`X-Timeout-Ms` = 남은 시간, 최대 15000) · 8초 WAIT · `AI_TIMEOUT` ≠ `MODEL_TIMEOUT` · 마감 전 결과 · 최종 실패 뒤. intent 다시 묻기는 C1 0.5.0 `utteranceId` |
| 9 | 끝 뜻 | C1 0.5.0 7번(`end_at` 칸은 안 만듦 — 서버가 `end` 받은 시각을 씀) |
| 10 | 예시 · 검사 | 새 예시 C2 정상 8개(4쌍) · 실패 1 · 틀린 예시 7, C1 정상 6개(3쌍) · 실패 4 · 틀린 예시 1. `examples/scenarios.md` 확인 장면 8개. `check_examples.py`에 `expect: schema_fail`, 새 `check_semantics.py` |

