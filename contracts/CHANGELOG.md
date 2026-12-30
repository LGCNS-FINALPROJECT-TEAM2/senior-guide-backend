# 계약 바뀐 기록

> 계약을 바꾸는 PR은 이 파일에 한 줄 더하고, 표의 승인자가 PR을 승인해야 머지해요.
> 깨지는 변경(칸 삭제 · 이름 변경 · 타입 변경 · 선택 → 필수)은 `/v2`로 새로 열어요.

| 계약 | 판 | 날짜 | 바뀐 것 | 쓴 사람 | 승인 |
|---|---|---|---|---|---|
| C1 앱 ↔ 서버 | 0.18.0 | 2026-12-22 | **12/24 계약 확정 초안**(+ 석주님 · 우진님 12/23 [안] 선택 칸 `Element.isPopup`(팝업 안의 칸인지, 창 소속만 · 닫기 허용 아님), 예시 baemin ok04 · 우진님 12/23 `intent` GUIDE: 안내 중 바꾸기 확인 「네 / 아니요」 뒤에는 `notices` 없이 `goal` + `say`, 예시 korail ok38 · ok39 · bad25 · bad26 · 우진님 3:56 `traces`에 `mapVersion` · `steps[].edgeId` [안] · 준우님 `Notice` `NO_INSTALLED_APP` · 되묻는 중 깔린 앱 없으면 STOP, 0.17.3 위, 옛 PR #17(해원님 12/9)에만 있던 것 옮김): C1-15 발화 원문 · 사용 기록은 운영 정리 작업이 지움(계정 서비스는 지울 일만 넣음) · `next.image` · `traces` · steps · element 닫음(`additionalProperties: false`) · `frameSig` 소문자 hex 64자 pattern · `image`+`imageUnavailable` 함께 금지(`not`) · 429 출처 = 서비스 안 IP 필터(V-67, 본문 · `Retry-After` 늘 붙음). ⚠ 모르는 칸 거절 · pattern은 보내는 쪽(앱)에 새 제약. 아래 「12/24 계약 확정 초안」 · (12/28 우진님 #55) [안] 버린 「네」 요청이 같은 `requestId`로 늦게 다시 오면 옛 `GUIDE` 대신 `WAIT` + `CONFIRM_CHANGED`(값은 이미 있던 것, 앱은 다른 `WAIT`과 같이 처리), 예시 korail fail19 · 지나간 화면의 늦은 재조회 · 재전송은 새 `confirmId`와 새 「네」를 못 바꿈, 이 `WAIT`에도 `sessionId` 없음 | 김우석 | 송석주 · 김우진 (대기) |
| C2 서버 ↔ AI | 0.7.1 | 2026-12-30 | **사진 분석 `/analyze` 7가지**(서현님 `analyze-c2-diff` 4 ~ 10번 · 우진님 동의 12/30, WBS 5.10.1.1). ① `edges`의 `source` · `to`는 AI가 아니라 서버가 채움 ② 새 선택 칸 `retry_hint`(`SCHEMA_INVALID` 뒤 같은 작업에서 최대 1번, 첫 요청부터 15초 안) ③ 모델 설정 누락 = 502 `UPSTREAM_CONFIG`, `upstream_status` null ④ `external_ai: false`면 400(`/pick` · `/intent`는 그대로 `UNKNOWN`) ⑤ 400 거절 = 보내면 안 되는 이름 9개 · 후보 번호 겹침 · 사진 데이터 오류 ⑥ 줄인 사진이면 `screen`을 꼭 보냄, 원래 크기를 모르면 서버가 `/analyze`를 부르지 않음(스키마는 선택 그대로) ⑦ `edges[].target`은 C3 `Selector` 칸만(`rid` 안 됨), `pick_by_user: true`면 `edges`는 `[]`. 뜻 검사 A1 ~ A6 · 예시 v070-ai ok12 · ok13 · bad14 · bad15 · fail01 ~ fail04, v040-ai ok01 고침. ⚠ C4 `privacy_closed`에 「보내면 안 되는 이름」 예외를 적는 것은 다음 C4 변경 때 같이 | 김우석 | 박준우 (대기) |
| C2 서버 ↔ AI | 0.7.0 | 2026-12-22 | **12/24 계약 확정 초안**(+ 12/23 [안] 선택 칸 `Candidate.is_popup`(C1 `isPopup`의 true · false만, null · 없음은 뺌), 예시 baemin-ai ok02 · bad02 · 준우님 12/22 `out_of_scope.reason` `no_installed_app` · `installed_apps` `[]`/null 뜻, 예시 v070-ai ok02, 0.6.6 위): ① httpx `PoolTimeout`(모델 호출 전 연결 자리 없음) = 새 코드 없이 503 `AI_BUSY` ② 새 칸 `goal.app_name`(목록 밖 앱 이름, 준우님 초안): `package` null 허용 · `ready` = `package` 또는 `app_name`(둘 중 하나만, `task` null은 `new`에서만) · `/pick`엔 없음 — 뜻 검사 S9 고침 · S12 추가, 예시 `v070-ai/` ③ `frame_sig` 64자 pattern · `analyze.image` 닫음(옛 PR #17). 더하기라 받는 쪽 깨짐 없음 | 김우석 | 박준우 · 김우진 (대기) |
| C3 커넥톰 | 0.7.0 | 2026-12-22 | **12/24 계약 확정 초안**(12/22 회의 · 앱 파트 3-05 · 우진님 2:33): 세 조회 공통 = 경로 `package` 200자 · 400 · 429 · 503 `Retry-After` · `X-App-Version`(C1과 같음). `category`는 `GET /v1/maps` 목록 · 지도 파일 · `AppSupport` 세 곳 모두 **값 또는 명시적 null만, 칸 생략은 틀림**. 지원 여부는 `support`로만. ⚠ 지도 파일은 `category`가 필수가 되어 모양 판 `c3/0.4.0` → `c3/0.5.0`(옛 판 파일은 다시 발행). 틀린 예시 `korail-map/bad11-category-omitted` | 김우석 | 김우진 · 송석주 · 박준우 (대기) |
| C4 공통 | 0.4.0 | 2026-12-22 | **12/24 계약 확정 초안**(0.3.3 위): `c2_errors` `AI_BUSY`에 PoolTimeout · `naming.privacy_closed` · `frame_sig.pattern` | 김우석 | 송석주 · 박준우 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.17.5 | 2026-12-23 | 우진님 #30 12/23, 검사만 좁힘(칸 · 뜻 그대로): `intent` 응답의 `CLARIFY_LIMIT`은 `STOP` 또는 `ASK` + `QUESTION` + 비어 있지 않은 `options`만. `PICK_BY_USER` · 선택지 없는 `ASK` · `CONFIRM`은 틀림. 예시 korail ok36 · ok37, 틀린 예시 bad21 ~ bad24 | 김우석 | 김우진 · 송석주 (대기) |
| C2 서버 ↔ AI | 0.6.8 | 2026-12-23 | 우진님 #30 12/23, 검사 S11만 좁힘: 새 요청 `clarify`는 `about`뿐 아니라 `missing`의 모든 값도 `package` · `task`만. 예시 korail-ai ok12, 틀린 예시 bad13 · bad14. `modify`의 날짜 질문(ok07)은 그대로 | 김우석 | 박준우 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.17.4 | 2026-12-22 | 우진님 #30 12/22 · 회의 2-01: ⚠ **뜻 변경** 되묻기 **2번까지**(서버가 새 질문을 보낼 때만 셈). 넘으면 앱 · 할 일은 그대로, 고를 거리가 있으면 `ASK` + `CLARIFY_LIMIT` 버튼만, 없으면 `STOP` + `CLARIFY_LIMIT`(「잘 알아듣지 못했어요」). 0.17.3까지는 `PICK_BY_USER`. `installedApps`로 좁히는 건 앱을 말하지 않았을 때만(준우님 #30) | 김우석 | 김우진 · 송석주 (대기) |
| C2 서버 ↔ AI | 0.6.7 | 2026-12-22 | 우진님 #30 12/22: 새 요청(`kind: new`)에서 되묻는 것은 `package` · `task`뿐, 검사 S11 · 틀린 예시 korail-ai bad10 ~ bad12(날짜 · 인원 · 출발역). `modify`로 정한 값을 바꾸는 ok07은 예외. `installed_apps`로 좁히는 건 앱을 말하지 않았을 때만, 직접 말한 앱은 빼지 않음(준우님 #30) | 김우석 | 박준우 · 김우진 (대기) |
| C4 공통 | 0.3.4 | 2026-12-22 | `clarify_limit` 1 → 2 · `counts`(새 질문만) · `after_limit` · `new_request_asks` | 김우석 | 김우진 · 송석주 (대기) |
| C2 서버 ↔ AI | 0.6.6 | 2026-12-22 | (같은 판, 설명만) 해원님 12/22: 「말하지 않은 값」 줄에 남아 있던 0.6.3 「꼭 받는 값은 AI 설정이 정하고 빠지면 한 번 되물음」을 지움. slot은 계약 · AI-02 설정(v3.2) 모두 선택, 되묻는 것은 `package` · `task`뿐. 예시 ok08은 0.6.5에서 이미 `ok08-intent-unsaid-date-ready`(날짜 없이 ready). 없앤 문구 목록에 한 줄 | 김우석 | 신해원 · 박준우 · 이서현 (대기) |
| C1 앱 ↔ 서버 | 0.17.3 | 2026-12-22 | 해원님 #플랫폼 12/22: ⚠ **`choices`(두 곳 · 「둘 중 어느 거예요?」) 없앰** — 하나로 못 정하면 모른다고만(12/16 화면 402 결정). 0.9 미만은 `choices` 없이 `PICK_BY_USER` + `AI_UNSURE` 「직접 골라 주세요」. 스키마 `choices: false`(어떤 응답에도 없음), 예시 korail ok35에서 뺌 · v090 ok05는 틀린 예시로 | 김우석 | 김우진 · 송석주 (대기) |
| C2 서버 ↔ AI | 0.6.6 | 2026-12-22 | (같은 판, 설명만) `alt_pick`은 칸 그대로 두되 서버가 앱에 보내지 않고 호출 기록에만(C1 0.17.3) | 김우석 | 박준우 · 김우진 (대기) |
| C4 공통 | 0.3.3 | 2026-12-22 | `confidence.mid` 0.6 없앰 · `below_high` = 0.9 미만은 choices 없이 직접 고르기(해원님 12/22) | 김우석 | 김우진 · 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.17.2 | 2026-12-22 | 우진님 #17 리뷰(우석님 12/22 정함), 설명만 · 모양 그대로: 429는 **서비스 안에서만** 보냄(계정별 한도 R7 · IP별 한도 = 서비스 안 필터 V-67 · 문자 한도). 정문(Caddy · 로드밸런서)은 429를 내지 않아 **429는 늘 본문 `ErrorResponse` + `Retry-After`**. 「정문 IP별 한도(R18), 본문 · 헤더 없을 수 있음」 5곳 고침. `LOGIN_BLOCKED`는 그대로 | 김우석 | 김우진 · 송석주 (대기) |
| C4 공통 | 0.3.2 | 2026-12-22 | `c1_errors` 429 `RATE_LIMITED` 출처 = 서비스 안에서만 · 본문 · Retry-After 늘 붙임(`ai_limit.ip_limit`과 맞춤) · `retry_after_default`는 안전장치로만. `LOGIN_BLOCKED` 줄 그대로 | 김우석 | 김우진 · 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.17.1 | 2026-12-22 | 우진님 #30 · 23일 연동 전 요청: ⚠ **뜻 변경** 외부 AI 동의를 **읽지 못하면**(DB 오류 · 시간 초과) `STOP` + `NO_AI_CONSENT`가 아니라 **503 `SERVER_BUSY` + `Retry-After`**(세션 그대로 · C2 안 부름 · 철회로 저장 안 함, 앱은 같은 `requestId`로 다시, 설정 화면으로 안 보냄). 구분 기준 = 꺼짐은 200 `STOP` + `NO_AI_CONSENT`, 못 읽음은 503. 503은 intent · next에 이미 있는 응답이라 모양은 그대로. (안내 서버 #31도 같이) 0.6 ~ 0.9 + C2 `alt_pick`이면 `choices` 두 곳(0.9.0부터 계약엔 있었고 서버가 이제 보냄) | 김우석 | 김우진 · 송석주 (대기) |
| C2 서버 ↔ AI | 0.6.6 | 2026-12-22 | (같은 판, 설명만 덧붙임) 서버가 동의를 읽지 못해도 C2를 부르지 않음(C1 0.17.1 503) | 김우석 | 박준우 · 김우진 (대기) |
| C4 공통 | 0.3.1 | 2026-12-22 | `no_ai_consent_response` 「읽지 못함」 줄 = C1 503 `SERVER_BUSY` + Retry-After · 세션 그대로(꺼짐 STOP과 구분, 우진님 12/22) | 김우석 | 김우진 · 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.17.0 | 2026-12-22 | 12/22 회의 · 팀장 12/21, 23일 시험판용으로 먼저: ⚠ **뜻 변경** ① 외부 AI 동의(`AI_OVERSEAS_TRANSFER`) = 가입 때 필수. 끄거나 서버가 읽지 못하면 `intent` · `next` 모두 `STOP` + `NO_AI_CONSENT`(source RULE) · **세션 끝**(앱은 `end` 안 불러도 됨) · C2 안 부름 · 읽지 못한 것은 철회로 저장 안 함. 0.9.0의 「국내 분류 모델로 이어 감」(GUIDE · PICK_BY_USER · ASK + `NO_AI_CONSENT`) 없앰, `choices`는 `AI_UNSURE`만 ② 강조는 AI 확신도 0.9 이상만: `source: AI` + `GUIDE` · `CONFIRM` + `target`이면 `confidence` 0.9 이상(스키마로 검사), 0.9 미만은 `PICK_BY_USER` + `AI_UNSURE`(0.6 ~ 0.9는 `choices`). 예시: ok04 · ok19 · ok28 · fail02 · bad02 · bad10 · v090 ok02 0.9 이상 · v090 ok05 0.55 → 0.75 · 새 ok35(0.86 → PICK_BY_USER) · bad20(0.86 GUIDE 틀림) · korail ok26 · v090 ok08(→ `ok08-next-no-consent-stop`) STOP · v090 ok06 → 틀린 예시 `bad05-choices-no-consent` | 김우석 | 송석주 · 김우진 (대기) |
| C2 서버 ↔ AI | 0.6.6 | 2026-12-22 | 설명만(칸 · 모양 그대로): `external_ai`는 늘 true(동의 없으면 서버가 C2를 안 부름, false 경로 없앰) · `confidence` 0.9 기준 설명. 예시 korail-ai ok02 · bad03 · bad05 · bad10 0.9 이상 | 김우석 | 박준우 · 김우진 (대기) |
| C4 공통 | 0.3.0 | 2026-12-22 | ⚠ 뜻 변경 `no_ai_consent_response` = STOP(동의 꺼짐 · 읽지 못함, 철회로 저장 안 함, 세션 끝, C2 안 부름) · `confidence.applies_to: [AI]` · `below_high` | 김우석 | 송석주 · 박준우 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.16.3 | 2026-12-22 | 우진님 #30 · 12/22 요청, 설명만 고침(칸 · 값 그대로): ① `installedApps` 지원 앱 목록 주소를 `GET /v1/maps`로 바로잡음(옛 `/v1/apps`는 앱 하나 지원 판정 주소) · 폰은 실행할 수 있는 앱 목록을 기기 안에서만 보고 서버엔 지원 앱 중 깔린 것만 보냄(해원님 12/21: 「설치 앱 전체 목록을 볼 수 없어」 문장이 사실과 다름) · 서버가 이름을 모르는 앱은 C2로 넘기지 않음 ② `PICK_BY_USER` `choices`: 두 곳을 **강조하지 않고 글로만** 알림(12/20 확정 「강조는 확신도 0.9 이상만」, C4 `confidence.mid`와 맞춤) | 김우석 | 김우진 · 송석주 (대기) |
| C2 서버 ↔ AI | 0.6.5 | 2026-12-22 | 12/19 팀장 확정(코레일 도착역 · 날짜는 화면에서 고름) · AI 파트 12/18: ⚠ 뜻 변경 **말하지 않은 값은 되묻지 않음**(0.6.3의 「`arrival` · `date`는 빠지면 한 번 되물음」 없앰, 모양은 그대로). 예시 v060-ai ok08 → `ok08-intent-unsaid-date-ready`(날짜 없이 ready). `installed_apps` 출처를 `GET /v1/maps`로 바로잡고 서버가 이름 모르는 앱은 뺀다고 적음 | 김우석 | 박준우 · 김우진 (대기) |
| C3 커넥톰 | 0.6.5 | 2026-12-22 | 우진님 #30 · #필기방 12/21(「C3에선 앱 이름이 빠져도 통과하지만 C2에선 필수」): `GET /v1/maps` 목록 `apps[].name`을 응답에 **꼭 있게**(required). 응답 칸이라 앱(받는 쪽)은 깨지지 않고, 운영(만드는 쪽)이 등록 때 이름을 꼭 넣음. 모양 판 그대로(`c3/0.4.0`) | 김우석 | 김우진 · 송석주 (대기) |
| C4 공통 | 0.2.11 | 2026-12-19 | 우진님 #30 리뷰: C2가 가리키던 `clarify_limit`을 C4에 새로 적음(값 1 · 안내 서버가 셈 · 고르기 버튼 대답은 횟수 안 늘림). C1 되묻기 설명도 이 값을 가리키게 함. 깨짐 없음(값은 C1 0.13.0과 같음) | 김우석 | 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.16.2 | 2026-12-19 | 우진님 #30 · #31 의견(#필기방 12/19): ① **`installedApps`에 `null` 허용**(`type: [array, null]`). 설명은 0.16.1부터 「칸 없음 · `null` = 정보 없음」이었는데 모양이 null을 막고 있었음. 예시 korail ok34(설치 앱을 확인 못 한 요청) ② `guideIntent` 설명: 네 · 아니요 버튼만 AI 없이 서버가 처리, **되묻기 고르기 버튼은 그 글자를 대답으로 C2에 넘김**([안], 12/24 계약 확정 때 다시). C2 `clarify.options`가 글자뿐이고 앱을 되물을 땐 `goal.task`도 비어 서버 혼자 목표 · 확인 문장을 만들 수 없음. 넘기는 것은 되묻기 횟수를 늘리지 않음(상한 1번 그대로). 깨짐 없음(받는 값이 넓어지기만) | 김우석 | 김우진 · 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.16.1 | 2026-12-19 | 우진님 #30 리뷰 4개: ① **모든 응답에 `X-Trace-Id` 헤더 선언**: 공통 오류 응답 17개(426 `UpgradeRequired` · 503 `ServerBusy` 포함)와 `/v1/health` 200 · 503(503 `Retry-After`는 그대로). 머리말 「모든 응답 헤더 `X-Trace-Id`」를 모양에도 맞춤, `check_common.py`가 C1 모든 응답을 검사(C3와 같은 검사, #29) ② `HealthResponse`를 `HealthUp`(200, `UP`만) · `HealthDown`(503, `DOWN`만)으로 나누고 다른 칸 금지(내부 상세 노출 막기) ③ `installedApps` 50개까지(C2와 같게) · 항목은 C3 `package` 모양 · 200자, `null`(정보 없음) · `[]`(깔린 지원 앱 없음) 구분 ④ `TraceBatch.steps[].screenKey` 모양 = C3 `ScreenKey`(`^[A-Z][A-Z0-9_]*$`, 64자). 예시 korail fail18(503 DOWN) · ok33(traces screenKey) · 틀린 예시 bad14 ~ bad19(200+DOWN · 503+UP · 내부 상세 · 앱 51개 · 앱 이름을 패키지로 · 소문자 screenKey). ⚠ 제한이 좁아짐: `installedApps`는 main에 이미 있는 칸. 앱은 지원 앱 목록 안에서만 보내서 50개 · 모양을 넘을 일이 없고, 안내 서버(#31 `GuideDtos`)는 아직 개수 · 모양 검사가 없어 서버 쪽도 맞출 일 · `screenKey`는 0.16.0 새 칸이라 쓰는 곳 없음 | 김우석 | 김우진 · 송석주 (대기) |
| C3 커넥톰 | 0.6.4 | 2026-12-19 | 우진님 #30 리뷰(C1 0.16.1과 맞춤), 모양 판 그대로(`c3/0.4.0`): ① `ScreenKey` 64자 상한(C1 traces `screenKey`와 같음, 지금 지도 key는 모두 20자 안) ② `/v1/apps` 목록 `package` 모양(지도 파일과 같음) · `name` 1 ~ 50자(C2 `installed_apps[].name`과 같음) | 김우석 | 박준우 · 송석주 (대기) |
| C2 서버 ↔ AI | 0.6.4 | 2026-12-19 | 서현님 요청(#ai 12/19), 더하기만이라 깨짐 없음: ① `AnalyzeInput.screen`(선택, `{w, h}`) = C1 next `device.screenW` · `screenH` 그대로, 줄인 사진과 화면 좌표 `bounds`의 비율용 ② `AnalyzeOutput.elements[].box` 설명 = `candidates[].bounds`와 같은 화면 좌표(사진 좌표 아님). 예시 v040-ai ok01-analyze 요청에 `screen` 1080×2400 | 김우석 | 박준우 · 이서현 (대기) |
| C1 앱 ↔ 서버 | 0.16.0 | 2026-12-18 | 석주님 #플랫폼 질문 · 우진님 답(12/17) · AI 파트(12/18), 더하기만이라 깨짐 없음: ① 새 주소 `GET /v1/health`(출입증 없음, 200 `UP` · 503 `DOWN` · 426, 바깥 주소, 안은 `/actuator/health`) ② endType `USER_REPORTED_DONE`(승차권 화면은 못 봤는데 어르신이 「마쳤어요」, `end` · `TraceBatch` 둘 다, 통계에서 `COMPLETED`와 따로) ③ 「끝내기」 = end 안 보냄 · 세션 유지, 「이어서 하기」 = 같은 sessionId에 새 requestId · snapshotId, 「닫기」 = `end(USER_STOP)` ④ `TraceBatch.steps[].screenKey`(선택, 커넥톰 화면 key 또는 null) ⑤ 426 풀기: 앱은 426을 저장하지 않고 앱 켤 때 · 「다시 확인」에서 health → 최소 판을 낮추면 200으로 풀림 ⑥ `installedApps` 설명(SFR-055: 지원 앱 목록 중 설치된 것만, 서버가 이름을 붙여 C2로). 예시 korail ok31 · ok32 · fail17 | 김우석 | 송석주 · 김우진 (대기) |
| C2 서버 ↔ AI | 0.6.3 | 2026-12-18 | 12/18 팀 결정 · SFR-055, 더하기만이라 깨짐 없음: ① 「말하지 않은 값」 = 모양은 모두 선택 그대로, **꼭 받는 값은 AI 설정 파일이 할 일마다 정하고 빠지면 clarify로 한 번 되물음**(서버는 필수 검사 안 함). 코레일 book_ticket = `arrival` · `date` ② `IntentInput.installed_apps`(선택, `{package, name}` 50개까지) = 폰에 깔린 지원 앱, AI는 이 안에서만 앱을 고르거나 되물음. 예시 v060-ai ok08(날짜만 빠져 되물음 · 설치 앱 목록) | 김우석 | 박준우 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.15.4 | 2026-12-19 | 석주님 #27 리뷰 설명만 고침, 칸 · 값 그대로: `components.responses.PhoneVerifyRequired` 「이미 씀」 → 「로그인에 이미 쓴 표」 + 가입에만 쓴 유효한 표는 409 뒤 로그인에 한 번 쓸 수 있어 403 아님(C4 0.2.10 `c1_errors` 403 · signup · login 설명과 같게) | 김우석 | 김우진 · 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.15.3 | 2026-12-18 | 우진님 #27 리뷰 설명만 고침, 칸 · 값 그대로: ① refresh 「앱 기다림 · 다시 보내기」 줄도 **서버 도착 시각** 기준으로 맞춤(서버 첫 발급 0초 · 앱 5초 재전송 → 9초 도착은 같은 답, 11초 도착은 도난 규칙) ② 「다음 401 때 다시 refresh」에 바로 아래 예외(처음 보낸 시각부터 10초 지난 같은 표는 안 보내고 이 기기만 로그인)를 이음 | 김우석 | 김우진 · 송석주 (대기) |
| C4 공통 | 0.2.10 | 2026-12-18 | 우진님 #27 리뷰: `c1_errors` 403 `PHONE_VERIFY_REQUIRED` 「이미 씀」 → 「로그인에 이미 쓴 표」, 가입에만 쓴 유효한 표는 409 뒤 로그인에 한 번 쓸 수 있어 403 아님 | 김우석 | 김우진 · 송석주 (대기) |
| C3 커넥톰 | 0.6.3 | 2026-12-18 | #10 리뷰 반영. 지도 조회 304·404와 공통 오류 응답에 `X-Trace-Id` 선언을 추가하고 모든 C3 응답의 `TraceId` 참조를 검사합니다. 304는 본문 없이 반환합니다. | 김우진 | 박준우 · 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.15.2 | 2026-12-17 | 우진님 #27 리뷰(석주님 동의): ① `phoneVerifyToken` 예외 순서 바로잡음 = 가입 답이 10초 안에 없으면 **같은 표로 가입 한 번 더**, 200이면 끝 · 409 `PHONE_TAKEN`일 때만 같은 표로 로그인(바로 로그인하면 첫 요청이 안 닿았을 때 401 `LOGIN_FAILED`), 새 예시 account/ok11(첫 요청 안 닿음 → 다시 가입 200) · ok10(답만 잃음 → 409 → 로그인) ② 번호 확인 표 `expiresIn` 300초(5분) ③ refresh 유예 10초는 **서버 도착 시각** 기준(늦게 도착한 다시 보내기는 연동 시험) | 김우석 | 김우진 · 송석주 (대기) |
| C4 공통 | 0.2.9 | 2026-12-17 | 우진님 #27 리뷰: `phone_code.verify_token_ttl_ms` 300000(5분, 인증번호 10분과 따로) · `refresh_reuse_grace` 서버 도착 시각 기준 · `wait_screens.text_rule_scope`를 단서 종류로 나눔([안], 우석님 12/17 「추천대로」): 결제 · 송금 글자는 입력 칸 없어도 민감(결제수단 고르기 화면), 가입 · 로그인 · 인증 글자는 그 종류의 입력 칸이 있을 때만(검색 칸은 안 셈) + 실기기 판정 사례 2개 | 김우석 | 김우진 · 송석주 (대기) |
| C3 커넥톰 | 0.6.2 | 2026-12-17 | AI 파트 요청 2개(이서현 · 박준우 12/17), 모양 판 그대로(`c3/0.4.0`, 선택 칸이라 앱은 몰라도 됨): ① `Edge.important`(선택, 없으면 true) = false면 앱이 말풍선 없이 테두리만(화면 명세 확정본 302 「중요하지 않은 단계」, 어느 단계인지는 AI 파트가 정함, 예시 지도엔 아직 안 씀) ② 뜻 검사 M9: `confirm: true` 선은 `important: false` 안 됨 + 틀린 예시 bad09 ③ 예시 ok01 = 커넥톰 명세서 v1.1: 도착역이 목록 밖이면 `e03d-scroll-station`(`K2_STATION` → 같은 화면, `SCROLL` `NEXT`, `repeat_until` `{arrival}`, 화면 305) · `map_version` 4 · (#25 리뷰 12/18) `e00-close-notice`는 `important: true`(시작 팝업은 말풍선 필요, 이서현) · M4 날짜 빈칸(`date_*`)은 그 업무 slots에 date가 있을 때만(박준우, 틀린 예시 bad10) · `min_margin` 설명을 커넥톰 명세서 v1.11에 맞춤(「단서 하나 차이」 삭제 · 일부만 맞거나 부딪히면 전체 후보 비교 · 로딩 화면은 바뀐 시점 · 기다린 시간) | 김우석 | 이서현 · 박준우 · 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.15.1 | 2026-12-17 | 석주님 리뷰(#20 · #21) 설명만 고침, 칸 · 값 그대로: ① refresh 유예 10초는 **처음** refresh를 보낸 시각(서버: 처음 새 표를 발급한 시각)부터 셈, 다시 보낸 시각 아님 ② `phoneVerifyToken` 설명에 예외: 가입 답을 못 받았거나 409 `PHONE_TAKEN`이면 버리지 말고 같은 표로 로그인, 앱이 버리는 때를 적음 | 김우석 | 송석주 · 김우진 (대기) |
| C4 공통 | 0.2.8 | 2026-12-17 | 석주님 리뷰(#20 · #22): `refresh_reuse_grace` · `refresh_wait` 10초 기준 = 처음 보낸 시각 · `wait_screens.detect`에 커넥톰 risk WAIT 줄 · 새 `combine`(커넥톰 · 폰 판정이 다르면 둘 중 하나라도 민감이면 민감) · 새 `text_rule_scope`([안]: 글자 단서는 입력 칸이 있을 때만, 일반 홈의 「회원가입」 버튼 하나로는 민감 아님, 실기기 뒤 다시 맞춤) | 김우석 | 송석주 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.15.0 | 2026-12-17 | 석주님 앱 PR #10 의견 남은 2개(규칙만, 칸 · 값 그대로라 깨짐 없음): ① **민감한 칸인지 애매한 입력 칸**은 값을 보내지 않고 `filled`만, `desc`에는 앱이 확실히 아는 칸 이름만(공통 규칙 「개인정보」 · `Element.filled`, C4 `uncertain_input_fields`) ② **앱이 꺼졌다 켜지면 다시 보내기가 아님**: `requestId` · `confirmId`를 저장하지 않고 새 `requestId` · `snapshotId`로, 확인 중이었으면 서버가 `confirmation` 없는 `next`를 보고 새 `CONFIRM`(「공통 번호 · 다시 보내기」 줄 · 「확인 뒤 짚기 흐름」). 예시 korail ok29(다시 켜진 뒤 확인 다시) · ok30(애매한 입력 칸) · (우진님 #26 리뷰 12/18) ok07 · ok29 `confirm.say`를 「예매 버튼이에요. 누르면 예약이 완료돼요. 누를까요?」로(커넥톰 명세서: 「예매」 뒤는 예약 완료, 결제는 다음 「결제」 확인) | 김우석 | 송석주 · 김우진 (대기) |
| C4 공통 | 0.2.7 | 2026-12-17 | 새 `sensitive.uncertain_input_fields`(일반 칸 기준 [안]: 글자 · 검색 입력 방식 + 민감 낱말 없음 + 비밀번호 칸 아님, 나머지는 `filled`만) · 새 `app_restart`(저장 안 하는 번호 · 다시 켜진 뒤 · 확인 다시) | 김우석 | 송석주 · 김우진 (대기) |
| C3 커넥톰 | 0.6.1 | 2026-12-17 | 커넥톰 명세서 v1.0(이서현 12/16, 승인 송석주 · 박준우) 맞춤, 모양 그대로(`c3/0.4.0`): ① 예시 ok01 = 명세서 「지도 수정안」: slots `arrival` · `date`만(출발역 · 인원 · 좌석은 어르신이 직접) · 경로 7화면 · 새 화면 4개(`K0N_NOTICE` · `K4S_SEAT_TYPE` · `K5S_TRAIN_SHEET` · `K6R_RESERVED` CONFIRM) · `K3_DATE` = 가는날 선택 시트 · `K6_RESERVE` = 좌석 선택(창측 · 내측) · 새 선 10개 · `e03` · `e07` → `PICK_BY_USER` · 「예매」 뒤는 예약 완료 팝업, 「결제」(confirm)로 결제 화면 WAIT · `min_margin` 0.2 · `map_version` 3 ② 뜻 검사 M4 예외 `RESERVED`에 엔진이 만드는 값 `date_home` · `date_ym` · `date_d` · `date_say` · `home_departure` · `home_passengers` · `home_seat`([안]) ③ 설명: `Selector` 부모 찾기(OCR은 위치, 누를 수 없는 A11Y 글자 칸도 `parentIdx`, C1 0.12.0) · `min_margin` null = 0.2 · 점수 계산식은 명세서. ⚠ 명세서 「A11Y 칸 parentIdx null」은 C1 0.11.0 기준이라 C1 0.12.0(12/16 합의)을 따름 | 김우석 | 이서현 · 송석주 · 박준우 (대기) |
| C3 커넥톰 | 0.6.0 | 2026-12-17 | 지도 파일도 12/15 팀 결정(SFR-037) · C4 0.2.6 `wait_screens`에 맞춤: 화면 `risk` + `WAIT`(민감 화면, 짚지 않고 기다림) + `sensitive_kind`(WAIT일 때만 필수, C4 kinds와 같은 값) · ⚠ **뜻 변경**: `CONFIRM` = 결제 · 송금 화면으로 **들어가는** 버튼이 있는 화면(옛: 결제 화면 자체) · `schema_version` `c3/0.4.0` · 뜻 검사 M3(WAIT 화면에서 짚기 금지) · 새 M8(결제 · 송금 WAIT로 들어가는 TAP은 confirm). 예시: 코레일 K6P_PAYMENT → WAIT PAYMENT · e11 동의 · e12 결제 선 지움 → e11-wait-pay(WAIT) · e10 「예매」 말에 「누르면 결제 화면이고, 거기서는 직접 해 주세요」 · 틀린 지도 5개를 새 지도에서 다시 만듦 + bad06(WAIT 화면에서 짚기) · bad07(kind 없음) · M3: STOP 화면도 PICK_BY_USER 금지(설명과 맞춤, 틀린 예시 bad08, 우진님 리뷰 12/17) | 김우석 | 박준우 · 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.14.0 | 2026-12-16 | 우진님 기능 명세 지적 · 12/15 팀 결정(결정 기록 12/16 밤): ① **민감 화면은 기다림**(SFR-037): 새 reason `SENSITIVE_SCREEN`(STOP, 세션 유지) + 선택 칸 `sensitiveKind`(PAYMENT · TRANSFER · AUTH · LOGIN · SIGNUP) · 공통 규칙 「민감 화면」 · ⚠ `tapPolicy` `SELF_INPUT` · `confirm.kind` `AGREE` · `LOGIN` 없앰(앱 미구현) · `CONFIRM`은 결제 · 송금 화면으로 **들어가는** 버튼에만 ② 화면 속 이름은 **송금 안내에서도 보내지 않음**(폰이 `[이름]`으로 가리고, 어르신이 말한 받는 사람과 맞는 이름만 `[받는 사람]`으로 표시, C4 `names`. 우진님 리뷰 12/17 · PLT-09 「이름 원문 0건」 · 12/15 결정) ③ `SCREEN_IMAGE` 선택 동의 기본 끔(PM 12/16) ④ `refresh` 확인 순서: 계정 상태 → 유예 → 표(PLT-41) ⑤ 「네」 대답 요청은 새 화면, 409 안 줌(PLT-04). 예시: korail ok15 · ok16 · ok20 → SENSITIVE_SCREEN, fail12 · fail13 → 좌석 화면 「예매」 · ok17 지움 · account ok03 SCREEN_IMAGE false · (우진님 리뷰 12/17) refresh 유예 전에 **그 기기의 로그아웃 · 만료**도 확인 · `SENSITIVE_SCREEN` 응답은 `source: RULE`만(틀린 예시 bad12) · 동의 설명 「선택 동의 셋 · 설정 하나」, 첫 조회 기본값은 `ROUTE_SHARE`만 true · `ConsentState`는 네 종류가 한 번씩(스키마 contains) · `CONFIRM TRANSFER`의 `recipient`는 `[받는 사람]`(이름 원문은 폰에만) · (우진님 리뷰 12/18) `source` MAP · RULE이면 `timing.aiMs` 0 검사(틀린 예시 bad13) | 김우석 | 송석주 · 김우진 · 박준우 (대기) |
| C3 커넥톰 | 0.5.0 | 2026-12-16 | `AppSupport.support` = `SUPPORTED` · `LEARNING` · `EXCLUDED` · `BLOCKED`(SFR-066 · ADR-18 0.4 · PLT-60 · 82). ⚠ `NOT_YET` · `CHECKING` · `retry_after_ms` 없앰(앱 미구현), EXCLUDED · BLOCKED는 `reason` 필수. 예시 apps ok03 → blocked · ok05 지움 · bad01 → blocked-no-reason. 지도 파일의 화면 `risk`(CONFIRM 결제 화면)는 그대로 — 다음 PR | 김우석 | 송석주 · 박준우 (대기) |
| C4 공통 | 0.2.6 | 2026-12-16 | 새 `sensitive.wait_screens`(kinds · detect [안] · packages · 기다림 · 이어 감) · `sensitive_screen_response` · `reason` + `SENSITIVE_SCREEN` · `tap_policy`에서 `self_input` 빼고 `confirm_then_guide`를 「들어가는 버튼」으로 · `handoff_packages` = 민감 화면 · `names` send `transfer_only` + `[이름]` | 김우석 | 송석주 · 박준우 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.13.0 | 2026-12-16 | 휴대폰 문자 인증 가입 · 로그인(SFR-006 · SIR-004 · 결정 기록 12/16): 새 주소 4개 `POST /v1/auth/phone/code` · `/verify` · `/signup` · `/login` + 요청 · 응답 모양 5개 · 오류 코드 6개(`VERIFY_FAILED` · `VERIFY_EXPIRED` · `LOGIN_FAILED` 401 · `PHONE_VERIFY_REQUIRED` 403 · `PHONE_TAKEN` 409 · `LOGIN_BLOCKED` 429) · 새 reason `APP_AI_LIMIT` [안] · 설명: 되묻기 상한 3 → 1번(TBD-14) · 출입증 15분 · 30일 · 「결정 모델」 → 「분류 모델」. 깨짐 없음(주소 · 값 더하기). 아래 「C1 0.13.0 · C4 0.2.5」 · 가입 재시도 두 경우(다른 폰 먼저 가입 · 내 가입 답 잃음) 모두 409 → 같은 표로 로그인, 표에 「가입에 씀」 표시(우진님 리뷰 12/17, 예시 ok10) | 김우석 | 송석주 · 김우진 (대기) |
| C4 공통 | 0.2.5 | 2026-12-16 | 새 `phone_code`(6자리 · 10분 · 5번 · 10분 막음 · 60초 · 하루 5통 · 문자 형식 끝줄 앱 해시) · 새 `confidence`(0.9 · 0.6, TBD-58) · 새 `app_ai_limit`(앱별 하루 500 [제안]) · `circuit_breaker.half_open_calls` 3 [제안] · `c1_errors` 6개 · `reason` + `APP_AI_LIMIT` · 고침: `end(USER_STOPPED)` → `USER_STOP` · 「결정 모델」 → 「분류 모델」 | 김우석 | 송석주 · 박준우 · 김우진 (대기) |
| C2 서버 ↔ AI | 0.6.2 | 2026-12-16 | 설명만: 「결정 모델」 → 「분류 모델」(용어집 M-06) | 김우석 | 박준우 (대기) |
| C1 앱 ↔ 서버 | 0.12.0 | 2026-12-16 | 앱 PR #10 의견 2 · 3(12/16 #플랫폼 합의): `Element.parentIdx`를 **누를 수 없는 A11Y 글자 칸에도** 허용(누를 수 있는 A11Y 칸은 null) · `/v1/auth/refresh`만 5초 기다리고 같은 표로 1번 다시, 그래도 네트워크 · 5xx면 로그인 화면 말고 안내 시작. 깨짐 없음(허용 범위가 넓어짐). 예시 ok28 · bad07(바뀜) · account ok06 구글 성공 응답. 아래 「C1 0.12.0 · C3 0.4.0 · C4 0.2.4」 | 김우석 | 송석주 (대기) |
| C3 커넥톰 | 0.4.0 | 2026-12-16 | 앱 PR #10 의견 1: `ETag` = `"<package>-v<map_version>-<appVersion>"`(없으면 `any`) · 앱은 대상 앱 버전이 바뀌면 `If-None-Match` 없이 다시 받음. ⚠ ETag 값 모양이 바뀜(앱은 값을 그대로 돌려줄 뿐이라 깨짐 없음) | 김우석 | 송석주 · 박준우 (대기) |
| C4 공통 | 0.2.4 | 2026-12-16 | `timeouts_ms.refresh_wait` 5000(앱, refresh만). `refresh_reuse_grace` 10초는 그대로 · 유예가 지난 표는 앱이 다시 안 보내고 이 기기만 로그인 · 12/17 보충 · 두 계정 서비스에서 한 번만 발급(유예 줄 잠금 + 새 표 쌍 암호화 10초 보관) | 김우석 | 송석주 · 김우진 (대기) |
| C2 서버 ↔ AI | 0.6.1 | 2026-12-16 | 설명만: `Candidate.parent_idx`가 A11Y 글자 칸에도 올 수 있음(C1 0.12.0) | 김우석 | 박준우 (대기) |
| C2 서버 ↔ AI | 0.6.0 | 2026-12-16 | AI 파트 질문 5개(AI-02 v3.4) · 우진님 할 일 8개: ① `book_ticket` slot `departure` · `arrival` · `date` · `time` · `passengers` **모두 선택**(PLT-01 ③ · SFR-016, 값이 있을 때만 형식 검사 S6) ② `goal.package` null은 `clarify` + `missing`에 `package`일 때만(입력은 `clarifying` + `asked: package`일 때만, `/pick`은 늘 글자, 스키마 + S9. 예외: 앱을 되묻던 중 범위 밖 말이면 `out_of_scope`가 입력 goal을 그대로, 우진님 리뷰 12/17 · 예시 ok07 · bad08) ③ `Meta`에 선택 칸 `llm_latency_ms`(외부 LLM 호출 시간, 안 불렀으면 null, 이름은 AI 파트 제안, S10 ≤ `latency_ms`) ④ `unresolved`는 필수 그대로, 「지금은 늘 `[]`」 설명 ⑤ 서버 호출 기록에 `latency_ms` · `llm_latency_ms` 같이 남기는 규칙. ⚠ 뜻 변경: ready 필수 칸 없어짐(서버가 받는 범위가 넓어짐, 깨짐 없음). 아래 「C2 0.6.0 · C4 0.2.3」 | 김우석 | 박준우 (대기) |
| C4 공통 | 0.2.3 | 2026-12-16 | 새 `c2_call_log`(7-1절): 서버의 C2 호출 기록 칸 목록 · `latency_ms` · `llm_latency_ms` 뜻 · 말 · 화면 글자 안 남김. 머리말 판 번호 고침(0.2.1 → 0.2.3) | 김우석 | 박준우 · 김우진 (대기) |
| C2 서버 ↔ AI | 0.5.0 | 2026-12-10 | AI 파트 수정 요청(TBD-42 · SFR-052): `PickOutput`에 선택 칸 `blocked: { reason, message }`(대상 앱이 막은 화면) · 있으면 `action: UNKNOWN` · reason 6개 [안] · message 30자. 깨짐 없음. 아래 「C2 0.5.0 · C1 0.11.0」 | 김우석 | 박준우 (대기) |
| C1 앱 ↔ 서버 | 0.11.0 | 2026-12-10 | 새 reason `SCREEN_BLOCKED`(STOP, 세션 유지) + 선택 칸 `blocked`. 결제 실패는 기존 `ASK` 그대로. 깨짐 없음(앱은 모르는 reason도 받을 수 있어야 함). 아래 「C2 0.5.0 · C1 0.11.0」 | 김우석 | 송석주 (대기) |
| C4 공통 | 0.2.2 | 2026-12-10 | `reason` + `SCREEN_BLOCKED` · 결제 실패 규칙에 「AI의 `payment_failed`도 같은 ASK」 한 줄 | 김우석 | 송석주 · 박준우 (대기) |
| C1 앱 ↔ 서버 | 0.10.0 | 2026-12-09 | 간편 로그인 3방식(SFR-006 12/9 밤): 새 주소 `POST /v1/auth/naver` · `/v1/auth/google` + 요청 모양 2개 · 오류 코드 `SOCIAL_AUTH_FAILED`(401). 기존 주소 · 칸 그대로(깨짐 없음), 「카카오 필수」 문구 → 「간편 로그인 필수(3방식)」 · 호칭용 이름은 폰에만. 아래 「C1 0.10.0 · C4 0.2.1」 | 김우석 | 송석주 (대기) |
| C4 공통 | 0.2.1 | 2026-12-09 | `c1_errors` + 401 `SOCIAL_AUTH_FAILED` · `REFRESH_INVALID` 앱 문구 「로그인 화면부터 다시」 | 김우석 | 송석주 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.9.0 | 2026-12-07 | 5.4.3 팀장 문안 C1-1 ~ 14(모두 선택 칸 · 값 추가 · 새 주소): `Element` `rid` · `cls` · status `NEED_IMAGE` · next `image` · `imageUnavailable` · `frameSig` · `goal` · 응답 `sessionId` · `choices` · `scroll.mode` · source `LEARN` · reason `AI_LIMIT` · 동의 `SCREEN_IMAGE`(네 항목) · intent `userContext` · 새 `POST /v1/guide/traces` · 모든 요청 `X-App-Version` + 426 `UPGRADE_REQUIRED`. ⚠ **뜻 변경**: `NO_AI_CONSENT` STOP → 외부 AI 없이 이어 감(C1-9) · 동의 항목 설명(C1-11) · `snapshotId` 뜻(C4-1). 아래 「C1 0.9.0 · C2 0.4.0 · C3 0.3.0 · C4 0.2.0」 | 김우석 | 송석주 · 박준우 · 김우석 (대기) |
| C2 서버 ↔ AI | 0.4.0 | 2026-12-07 | C2-1 ~ 8: 새 `POST /ai/v1/analyze`(처음 보는 화면 분석) · `Candidate` `rid` · `cls` · `label` · `does` · `PickOutput` `alt_pick` · action `DONE` · `external_ai` · intent `user_context` | 김우석 | 박준우 (대기) |
| C3 커넥톰 | 0.3.0 | 2026-12-07 | ⚠ **뜻 변경**(C3-1): category 값 → 구글 플레이 이름 `COMMUNICATION` · `TRAVEL_AND_LOCAL` · `FOOD_AND_DRINK`(지금 데이터는 예시뿐) · `schema_version` `c3/0.3.0` · Edge source + `ai` · 새 `GET /v1/apps/{package}`(SUPPORTED · LEARNING · NOT_YET · EXCLUDED + 우리 추가 `CHECKING`) · 지키는 규칙(발행 파일에 후보 상태 없음) 적음 | 김우석 | 박준우 · 송석주 (대기) |
| C4 공통 | 0.2.0 | 2026-12-07 | ⚠ **뜻 변경**(C4-1): `ids.snapshotId` · 새 `frame_sig` · `status` + `NEED_IMAGE` · `reason` + `AI_LIMIT` · `c1_errors` + 426 · `compat`(C4-3) · `ai_limit`(C4-4) · `request_limits.image_body_kb` 2048 · `no_ai_consent_response` · 가리기 `rid_masked: false` · `image` · `sent_outside` 사진 | 김우석 | 송석주 · 박준우 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.8.0 | 2026-12-04 | 12/4 폰 실측(코레일 · 카톡 송금 · 배민) 1묶음: `Element` `enabled` · `checked` · `scrollable` · `parentIdx`(모두 선택) · next `ASK` + `ask` · next `OPEN_APP` + `app`(다른 앱 → 목표 앱으로 돌아가기) · `confirm.kind` `REMOVE` · 413 `PAYLOAD_TOO_LARGE` · `Retry-After` 헤더 · 글자 한도 · 화면 밖 칸 빼기 · OCR 칸도 target. 깨짐 없음. 아래 「C1 0.8.0 · C2 0.3.0」 | 김우석 | 송석주 · 박준우 (대기) |
| C2 서버 ↔ AI | 0.3.0 | 2026-12-04 | `Candidate`에 `enabled` · `checked` · `scrollable` · `src` · `parent_idx`(선택) · `PickOutput.action` + `ASK`(`ask`{slot · question · options}). ⚠ AI 출력에 새 값이라 서버가 먼저 받을 수 있어야 함 | 김우석 | 박준우 (대기) |
| C4 공통 | 0.1.0 (문구 · 값 더함) | 2026-12-04 | `numbers_masked_patterns` · `numbers_not_masked`(날짜 · 시각 · 금액 · 열차 번호는 안 가림) · `handoff_packages` · `return_phrases` · `other_app_response` · self_input에 지문 창 · 남의 글 · 긴 글 · 잔액 · 이름 · 화면 글자 저장 금지 | 김우석 | 송석주 (대기) |
| C1 · C4 | 0.8.0 (설명만) | 2026-12-04 | 논리 구성도 12/4 오후 반영, 모양은 그대로: 404 `SESSION_NOT_FOUND`는 세션이 정말 없을 때만 · DB 다중 AZ 전환(30 ~ 60초) 중엔 503 `SERVER_BUSY` + `Retry-After` → 같은 requestId로(시간 표 한 줄) · 출입증 없는 주소(카카오 로그인 · 갱신)는 정문 IP별 한도 R18 → 429, 정문 429는 본문 · `Retry-After`가 없을 수 있음 · 계정 ×2(같은 서명 키 · 갱신 유예 기록은 DB) · 「결제 · 예매 · 송금 · 로그인 = 대상 앱의 것」 낱말(C1 머리말 · C4 `tap_policy`) · **미리 갱신**: 켤 때 · 안내 시작 전 출입증 남은 10분 이하면 먼저 refresh(C4 `access_refresh_before` 600000, 앱 동작 · 모양 그대로) | 김우석 | 송석주 (대기) |
| C3 커넥톰 | 0.2.0 | 2026-12-04 | 준우님 코레일 초기데이터 양식 v0.2 · 12/4 폰 실측(k01_home): 선택자 · `tokens`의 「글자」 = `text`, 비면 `desc` · 글자 칸이 `parentIdx`를 가지면 부모를 짚음 · 새 선택 칸 `text_not_has` · ⚠ 스크롤 `DOWN/UP` → `NEXT/PREV`(C1 · C2와 같은 이름, 이름 바꿈이지만 아직 쓰는 곳 없음) · `schema_version` `c3/0.2.0` · 예시 K1_MAIN을 실제 화면 글자로. 아래 「C3 0.2.0」 | 김우석 | 박준우 · 송석주 (대기) |
| C3 커넥톰 | 0.1.0 | 2026-12-03 | 첫 지도 파일 모양(`c3-connectome.schema.json`) · 내려받기 API(`c3-maps.openapi.yaml`: 지원 앱 목록 · 앱별 지도 · ETag 304) · 코레일 예시 지도(설명용) · 뜻 검사 M1 ~ M7(`tools/check_map.py`) · 화면 위험 등급 NONE · CONFIRM(말하고 확인 뒤 짚기) · STOP. 이유는 docs/ADR-05 | 김우석 | 박준우 · 송석주 (대기) |
| C4 공통 | 0.1.0 | 2026-12-03 | 첫 공통 파일: 상태 · 이유 · C1 HTTP 오류 · C2 오류 → C1 응답 짝 · 시간 한도 · 민감 화면(짚기 정책: 그냥 · 확인 뒤 · 칸만 · 안 짚음). C1 · C2 값은 `tools/check_common.py`로 C4와 같은지 검사 | 김우석 | 송석주 · 박준우 · 김우진 (대기) |
| C1 앱 ↔ 서버 | 0.7.0 | 2026-12-03 | ⚠ 깨지는 변경 3개(인증 주소 · STOP 뜻 · 새 상태 `CONFIRM`): 카카오 로그인 필수 · 확인 뒤 짚기 · STOP은 못 읽는 보안 화면만 · 입력 칸 `filled`. 아래 「C1 0.7.0」 | 김우석 | 송석주 (대기) |
| C4 공통 | 0.1.0 (값 더함) | 2026-12-03 | C1 0.7.0에 맞춰 값 목록에만 더함: `status` + `CONFIRM` · `reason` + `CONFIRM_CHANGED` · `USER_DECLINED` · `c1_errors` + 401 `KAKAO_AUTH_FAILED` · `REFRESH_INVALID`. 다른 내용은 그대로(판 번호를 올릴지는 우석님) | 김우석 | 송석주 · 박준우 · 김우진 (대기) |
| C2 서버 ↔ AI | 0.2.2 | 2026-12-03 | 준우님 PR #9 3차 리뷰 1: 새 값 없는 modify + clarify에서 되묻는 slot 보존 뜻 검사 S8(모양은 그대로). 아래 「C2 0.2.2 · C1 0.6.1」 | 김우석 | 박준우 (대기) |
| C1 앱 ↔ 서버 | 0.6.1 | 2026-12-03 | 준우님 PR #9 3차 리뷰 2: GUIDE 설명을 next · intent로 나눔 · 재시도 「원인별」 지움(설명만). 아래 「C2 0.2.2 · C1 0.6.1」 | 김우석 | 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.6.0 | 2026-12-03 | 석주님 「C1 백엔드 협의사항」(12/3) 3 · 4번: GUIDE는 target · scroll 중 정확히 하나 · feedback `relatedRequestId`(필수) · 다시 보내기는 같은 requestId(서버가 중복 처리 안 함). 아래 「C1 0.6.0」 | 김우석 | 송석주 (대기) |
| C1 앱 ↔ 서버 | 0.5.0 | 2026-12-03 | 준우님 PR #9 리뷰 반영: intent 다시 묻기 · 안내 밖 단계별 · 시간 정책 · end 뜻. 아래 「C1 0.5.0」 | 김우석 | 송석주 (대기) |
| C2 서버 ↔ AI | 0.2.1 | 2026-12-03 | 준우님 PR #9 2차 리뷰: 목록 slot 변경 검사 · 같은 slot 여러 변경 검사(모양은 그대로). 아래 「C2 0.2.1」 | 김우석 | 박준우 (대기) |
| C2 서버 ↔ AI | 0.2.0 | 2026-12-03 | 준우님 PR #9 리뷰 10개 반영. 아래 「C2 0.2.0」 | 김우석 | 박준우 (대기) |
| C1 앱 ↔ 서버 | 0.4.0 | 2026-12-03 | 첫 계약 파일(API 명세 v0.3 2절에서 옮김). 아래 「v0.3에서 바뀐 점」 | 김우석 | 송석주 (대기) |
| C2 서버 ↔ AI | 0.1.0 | 2026-12-03 | 첫 계약 파일(API 명세 v0.3 3절 + AI-02 v1.0). 아래 「C2 0.1.0」 | 김우석 | 박준우 (대기) |

## 12/24 계약 확정 초안: C1 0.18.0 · C2 0.7.0 · C3 0.7.0 · C4 0.4.0 (12/22, #30 51dbdbd 위)
12/22 회의 · 디코에서 「12/24 계약에 넣자」고 한 것 중 정해진 것을 모았어요. 동의 멈춤 · 0.9 강조 · choices 없앰 · 429 출처는 이미 #30(C1 0.17.0 ~ 0.17.3)에 들어가 있어 여기엔 다시 넣지 않았어요.

| # | 정한 것 | 바뀐 곳 |
|---|---|---|
| 1 | AI 서버 httpx `PoolTimeout`(모델 호출 전 연결 자리 없음)은 새 코드 없이 503 `AI_BUSY` | C2 실패 코드 표 · C4 `c2_errors` |
| 2 | `category`는 목록 · 지도 파일 · `AppSupport` 모두 값 또는 명시적 null, 생략 금지. 지원 여부는 `support`로만 | C3 두 파일 · `c3/0.5.0` · 예시 `korail-map/bad11` |
| 3 | 옛 PR #17(해원님, `fix/5.4.3-review-1209` 671be2d)에만 있던 4가지 | C1-15(발화 원문 · 사용 기록 = 운영 정리 작업이 지움) · `privacy_closed`(C1 `next.image` · `traces` · steps · element, C2 `analyze.image`) · 429 출처 · `frameSig` 64자 pattern + `image`와 `imageUnavailable` 함께 금지(`not`). 예시 frameSig · frame_sig 63자 15곳(파일 11개)을 64자로, 틀린 예시 v090 bad06 · bad07. 검사기 `strict()`가 `type: [object, null]`도 닫음 |
| 4 | 준우님 C2 `app_name`: `goal.package` null + `app_name` 허용, ready = `package` 또는 `app_name`(10번에서 고침) | C2 `Goal` · `IntentInput` · `IntentOutput` · 뜻 검사 S9 · S12 · 단위 시험 5개 · 예시 `v070-ai/` 6개 |
| 5 | 준우님 12/22: 그 일을 할 지원 앱이 폰에 없음 = `no_installed_app`(SFR-055). `installed_apps` `[]`(확인했고 0개)와 null(모름)을 나눔. 되묻는 중이면 서버가 `STOP` + `OUT_OF_SCOPE`로 세션 끝, 안내 중이면 알리고 이어 감 | C2 `OutOfScope.reason` · `installed_apps` 설명 · C1 안내 밖 요청 표 · `Notice.reason` `NO_INSTALLED_APP` · 예시 `v070-ai/ok02` |
| 6 | 우진님 12/22 2:33: C3 세 조회 공통 = 경로 `package` 200자 · 모양 검사 · 400 · 429 · 503에 `Retry-After` · `X-App-Version`은 C1과 같은 규칙 | C3 `c3-maps` 경로 · 응답 · 설명 |
| 8 | 서현님 · 우진님 12/22: 날짜 빈칸을 둘로 나눔. `{date_say}` = 읽어 주는 말(「2027년 1월 5일」), `{date_md}` = 달력 칸 찾기(「1월 5일」, 연도 없음). slot `date`에서 엔진이 만듦(AI slot 추가 없음). 이 빈칸 규칙만으로는 지도 v6이 걸리지 않지만, `c3/0.5.0`(2번) 때문에 **v6은 새 검사를 통과하지 못함**. 다음 판(map_version 7)을 `c3/0.5.0`으로 발행 | `check_map.py` RESERVED · DATE_RESERVED |
| 9 | 우진님 · 수경님 12/22: 선마다 어느 목표 항목용인지 `target_slot`(선택, [안]). 출발 · 도착이 같은 역 화면을 쓸 때 화면 글자 없이 고름. 그 업무 slots에 있는 이름만(M10). 예시 ok01 도착 · 날짜 선 7개에 넣음 | C3 Edge `target_slot` · `check_map.py` M10 · 예시 `korail-map/bad12` |
| 7 | 우진님 12/22 3:56: 경로 기록(`traces`)은 성공한 안내도 같이 보내고, 커넥톰 판 번호 · 선 id를 실음(운영이 성공 · 실패율과 「서로 다른 3명」을 셈, PLT-64 · 83) | C1 `TraceBatch.mapVersion` · `steps[].edgeId` [안] |
| 10 | 서현님 12/22 #플랫폼(AI PR #23): 「앱만 열어 줘」 = `package`만 있고 `task` null로 ready. S12를 「ready면 앱(package 또는 app_name)」으로 고침(전엔 task 또는 app_name), 예시 v070 ok03 · bad01 바꿈. 서버는 「네」 뒤 `OPEN_APP`만 보내고 안내할 일 없음 [안] | C2 `Goal.task` · `IntentOutput` ready 조건 · 뜻 검사 S12 · 단위 시험 · 예시 v070-ai ok03 |
| 11 | 우진님 · 준우님 12/23: 확인 문장은 `changes`의 바뀐 것을 모두 담고, 앱은 화면과 음성 둘 다로 알림. 도착역만 말해 놓고 날짜까지 「네」로 바뀌던 일 때문. 문장 안의 값은 표현이 여러 가지라(「12월 25일」 · 「모레」) 자동 검사는 넣지 않음 | C2 `IntentOutput.confirm` 설명 · C1 `intent` 설명 |
| 12 | 우진님 12/23(#필기방): 앱 버전에 맞는 발행본 고르기. 범위에 드는 판 중 `map_version`이 가장 큰 것, 없으면 404 → 앱은 저장본 · 내장본도 안 씀. 목록의 판 번호와 받은 판 번호가 다를 수 있음. ⚠ **뜻 변경**: 진행 중 안내는 새 판이 아니라 시작한 판을 끝까지. 구현은 1월(12/24 시험은 지금 발행본 그대로) | C3 `c3-maps` 설명 · `getMap` · `MapIndex.map_version` |
| 13 | 우석 12/23(5.1.2.1): 민감 화면 단서 더하기 [안]. 「N원 결제」 버튼 + 「결제 … 동의」가 함께 있으면 PAYMENT(코레일 실제 결제 화면에 「결제수단」 · 「카드 번호」가 없음). 결제 앱 이름 규칙은 그 앱이 목표 앱이 아닐 때만. 앱 · 서버가 같은 규칙을 써요. 실기기 확인은 아직 | C4 `sensitive.wait_screens.detect` · `packages` |
| 14 | #41 리뷰(준우님 · 우진님 · 석주님 12/23) C1: `intent` GUIDE ②의 `goal`은 null 금지 · `say`와 알림 글은 공백만 금지 · 앱 처리 순서(목표 → 알림, 없으면 say → `next`) | C1 `IntentResponse` · `Notice.text` · 틀린 예시 korail bad27 · bad28 · `test_intent_change.py` |
| 15 | #41 리뷰(준우님) C2: `add` · `modify`의 ready는 `task` 글자 필수 · `package`와 `app_name`은 하나만 · 공백 이름 금지 · S9는 ready와 입력 그대로인 out_of_scope만 예외 | C2 `Goal` · `IntentOutput` · 뜻 검사 S9 · S12 · 단위 시험 4개 · 틀린 예시 v070-ai bad04 ~ bad06 |
| 16 | #41 리뷰(우진님 · 준우님 · 석주님) C3: 새 지도는 맨 위 `app_version_range.to` 필수(화면 · 선의 `valid.to`는 선택) · 지도 파일과 `AppSupport.package` 200자 · 선 id 64자 · 지도 조회 두 개에도 426 · `Retry-After` 필수 표시 · 안내 서버는 여러 판을 함께 들고 있음 · 503 · 통신 실패 때 쓸 수 있는 사본 | C3 두 파일 · 예시 `korail-map/bad13` ~ `bad15`, `apps/ok05` · `fail01` · `fail02` |
| 17 | #41 리뷰(우진님 · 석주님) [안], 12/24 확정: 목록 번호가 같아도 **안내를 새로 시작하기 전마다 조건부 재조회**. 서버는 철회와 앱 버전을 따져 다시 고른 뒤 304 · 200 · 404 | C3 「철회를 알아채기」 · `examples/map-select/cases.json`(20번에서 8개로) · `check_map_select.py` |
| 18 | 발행 도구(우진님 #41): 새 DB와 새 발행은 `c3/0.5.0`만 받음. ⚠ 0.4.0 이력이 있는 DB에는 `c3-ops.sql`을 다시 돌리지 않고 별도 이행이 필요(우진님). v7 발행 준비 전까지 이 PR은 병합하지 않음 | `dev/spring/c3-ops.sql` · `publish_c3.py` · `test_c3_stage.py` |
| 19 | 석주님 · 우진님 12/24: 「네 / 아니요」 뒤 `WAIT`이 와도 대답을 버리지 않음. `stuck: WAITING`만 예외, 같은 화면 · 대상 · 목표 · 금액 · 유효 시간 안에서만 | C1 「확인 뒤 짚기 흐름」 · `stuck` · 예시 korail ok40 |
| 20 | 우진님 12/24: 상한(`to`)이 없는 옛 판은 철회하지 않았어도 목록 번호 · 파일에서 빼고, 남는 판이 없으면 404. ⚠ 17번의 「7이 철회되면 6을 줌」 예시를 404로 바꿈. v7 발행 뒤 켬 | C3 「발행본 고르기」 · `check_map_select.py` · `map-select` 예시 8개 |
| 21 | 수경님 · 우진님 12/24: 화면 점수 차이가 `min_margin`보다 작을 때만 `required_text`를 보고, 모두 맞는 후보가 하나일 때만 정함. 0.6.x의 「있으면 먼저 봄」을 바꿈. 실기기 확인 전 | C3 `min_margin` · `required_text` 설명 |
| 22 | 우진님 12/24: `edgeId`에 값이 있으면 `mapVersion`도 꼭(없으면 400). null을 보내는 것은 그대로 받음 | C1 `TraceBatch` · 예시 v090 ok13 · bad08 |
| 23 | 서현님 · 우진님 12/24 [안]: 화면 307 설명 글 `help`(선택, 120자). 없으면 앱 기본 안내. 석주님 12/24 동의 | C3 Edge `help` · C1 `next` 응답 `help` · 예시 `korail-map/bad16` |
| 24 | 우진님 · 석주님 · 서현님 12/24: 직접 고르기를 셋으로 나눔. `pickMode`(`UNSURE` · `EACH` · `AREA`)와 테두리를 그릴 번호 `pickTargets`. 판단과 대상은 AI, 번호 확인은 서버, 위치 계산과 테두리는 앱. 화면이 바뀌거나 번호가 안 맞으면 강조 없이 직접 고르기. 12/30은 `UNSURE`만, 나머지는 1월(준우님). [안] `EACH` · `AREA`에는 `reason`을 넣지 않음. 커넥톰(C3)에는 아직 안 넣음 | C1 `next` 응답 · C2 `PickOutput.pick_mode` · `pick_targets` · 뜻 검사 S14 · 예시 korail ok42 · ok43 · bad30 ~ bad33, baemin ok05, v070-ai ok05 · ok06 · bad09 ~ bad11 |
| 25 | 서현님 · 우진님 12/24: 「자리 바꿀래요」 신호. C2 `reselect_seat`(안내 중 기차표 예매의 modify, 목표 그대로, 이때만 `changes`가 비어도 됨) → 「네」 뒤 C1 `reselectSeat`. `seat` 칸은 만들지 않음. AI 구현과 평가는 1월 | C1 `IntentResponse` · C2 `IntentOutput` · 뜻 검사 S13 · 예시 korail ok41 · bad29, v070-ai ok04 · bad07 · bad08 |
| 26 | 준우님 12/24(#41): S5를 지금 AI · 서버 동작에 맞춤. ① 메뉴 하나는 글자, 더하면 목록이어도 됨(한 값 = 항목 하나짜리 목록) ② 안내 중 다른 앱 · 할 일을 새로 요청하면(`kind: new`) `changes`는 `[]`. 예외는 나중에 없애는 쪽으로 정리 | C2 `Change` · `changes` 설명 · 뜻 검사 S5 · 단위 시험 · 예시 v070-ai ok08 · ok09 |
| 27 | 준우님 12/24(#41): 「자리랑 날짜 바꿔 줘」는 날짜를 `changes`에 넣고 `reselect_seat`도 `true`, 확인 문장에 둘 다. `goal.package`의 「ready에서는 늘 글자」 문구를 `app_name` 규칙에 맞춤 | C2 `reselect_seat` · `Goal.package` · 「앱을 모를 때」 표 · C1 `reselectSeat` 설명 · 예시 v070-ai ok07 · bad12 |
| 28 | 석주님 · 우진님 12/24(12/22 회의 2-04) [안]: 넘겨도 목록이 그대로면 앱이 `stuck: NO_MOVE`로 알림. 서버는 목록 끝으로 보고 AI를 부르지 않음. ⚠ 옛 서버는 모르는 값이라 서버를 먼저 배포 | C1 `next` `stuck` · 「긴 목록」 · C4 `list_scroll` · `ids.snapshotId`(같은 번호를 쓰는 예외에 더함, 우진님) · 예시 korail ok44 |
| 29 | 서현님 12/24(#41): `app_name`은 「깔린 앱에 없는 앱」이 아니라 **지원 앱 목록에 없는 앱**. 지원 앱이면 안 깔려 있어도 `package` 그대로. `installed_apps` 설명의 옛 「지금처럼 out_of_scope」도 `app_name`으로 고침. 앱만 열기와 연 뒤 안내의 구분은 1월에 | C2 「목록 밖 앱 이름」 표 · `Goal.app_name` · `installed_apps` 설명(글만, 모양은 그대로) |
| 30 | 우진님 12/24: 되묻는 중에는 앱이나 할 일이 바뀌어도 달라진 값을 `changes`에 모두 적음. S5 규칙은 그대로이고 설명과 예시만 더함. 서버는 이 경우 `changes`가 비어 있는 옛 답도 받음 | C2 `changes` 설명 · 예시 v070-ai ok10 · ok11 · bad13 |

- ⚠ **`traces` · 사진 칸은 「모르는 칸 무시」(C4 `unknown_fields`)의 예외**예요(C4 `privacy_closed`). 여기에 칸을 더할 때는 서버를 먼저 배포하고 앱을 나중에 배포해요. 순서가 바뀌면 옛 서버가 400을 돌려줘요(준우님 #41)
- ⚠ 확인 필요: ① `X-App-Version` 필수 여부. 우진님께는 「C1처럼 필수」라고 했지만 C1도 필수가 아니에요(없으면 막지 않음). 필수로 하려면 C1 · C3 같이 바꿔야 해서 12/24에 정함 ② `no_installed_app` 이름(준우님 초안)
- 아직 정하는 중(이 초안에 없음, 12/24 회의 대신 #플랫폼 글로): 이어서 하기 7일 기한(화면 504) · 깔린 앱 목록을 AI에 보낼지(`GUIDE_SEND_INSTALLED_APPS`) · 「등록 안 한 앱」 범위 밖 · 313 확인 뒤 짚기(석주님)

## C1 0.13.0 · C4 0.2.5: 바뀐 점 (12/16 밤, 휴대폰 문자 인증 · 기능 명세 대조)
근거 = 결정 기록 12/16 「자체 회원가입: 휴대폰 문자 인증번호만(비밀번호 없음)」 · 기능 명세 PLT-54 · 55 · 59 · 46 · 48 · APP-01-13(워크스페이스 A-03) · 우석 PC 검토 「기능명세 꼼꼼 검토 12/16」. 명세는 주소 · 오류 코드를 「[안] · C1에 없음, 계약 PR」로 적어 두고 기다리고 있었음.

| # | 고친 것 | 고른 이유 · 안 고른 것 |
|---|---|---|
| P1 | 주소 4개: 번호 보내기 `phone/code` → 확인 `phone/verify`(표 + `registered`) → `phone/signup` 또는 `phone/login` | 명세 PLT-54 · 55 · 59 순서 그대로. 이름은 명세의 `verifyEmailRequest`(문자인데 「이메일」)를 `authPhoneCodeRequest` 등으로 바꿈. 안 고른 것: 확인에서 바로 출입증(가입 · 로그인 구분이 서버 안으로 숨어 명세 두 기능과 안 맞음) |
| P2 | 번호를 보낼 땐 가입 여부를 안 알려 주고, 번호를 맞힌 뒤에만 `registered` | 번호만 넣어 회원인지 알아내는 것을 막음(PLT-55). 맞힌 뒤엔 그 번호 주인이라 알려도 됨 |
| P3 | 오류 6개. 명세 5개에 `VERIFY_EXPIRED`를 더함 | 명세는 「틀림」 · 「10분 지남」을 둘 다 401로만 적어 앱이 문구(다시 넣기 / 다시 받기)를 못 가름 |
| P4 | 문자 끝줄에 앱 해시 11자(C4 `sms_format`), 해시 값은 앱 파트 | 결정 기록 12/16 「완전 자동(SMS Retriever)」. 해시가 없으면 자동 입력이 안 됨 |
| P5 | `resendAfterMs`(명세는 `retryAfterMs`) | C1 안내 응답의 `retryAfterMs`(WAIT 뒤 다시 묻기)와 이름이 같아 뜻이 섞임 |
| P6 | `APP_AI_LIMIT`을 `AI_LIMIT`과 따로 [안] | 계정 한도와 앱 전체 한도는 어르신 문구 · 운영 경보가 다름. 안 고른 것: `AI_LIMIT` 하나(앱이 문구를 못 가름) |
| P7 | C4 `confidence` 0.9 · 0.6 | 서버 설정값이지만 AI(AI-NF-03) · 앱이 같은 값을 보게 한곳에 적음 |
| P8 | 설명 고침: 되묻기 3 → 1번(TBD-14) · 출입증 15분 · 30일(플랫폼 결정 5-4) · `USER_STOPPED` → `USER_STOP`(C1 endType 이름) · 「결정 모델」 → 「분류 모델」(용어집 M-06, 「결정 모델」은 안 쓰는 말) | 명세와 계약이 서로 다르게 적혀 있던 것 |

- **확인 필요**: 번호 확인 표 남은 시간(`verify_token_ttl_ms`) · 문자 업체 단문 90바이트 기준 · 앱 해시 값(개발판 · 출시판) · 60초 · 하루 5통 · 앱별 500 · 반열림 3번은 [안] · [제안]. 서킷 값은 「12/9 실측 뒤 고침」이었는데 실측 기록이 없어 임시값 그대로
- **예시**: `examples/account/` ok07 번호 받기 · ok08 확인 · ok09 가입 · fail02 이미 가입 · fail03 5번 틀림 / bad05 5자리 · bad06 줄(-) · bad07 이름을 보냄

## C1 0.12.0 · C3 0.4.0 · C4 0.2.4: 바뀐 점 (12/16, 앱 PR #10 의견 3개)
근거 = 석주님 앱 PR #10 의견 → 우진님 정리 → 12/16 #플랫폼에서 「세 개 다 우진님 안대로」(우석). 앱 · 인프라 쪽 할 일은 #앱 12/16 우진님 글.

| # | 고친 것 | 고른 이유 · 안 고른 것 |
|---|---|---|
| A1 | C3 `ETag`에 대상 앱 버전 · 앱은 버전이 바뀌면 `If-None-Match` 없이 | 옛 ETag로 304가 나가 옛 버전 범위 지도를 계속 쓰는 구멍. 앱 · 서버 두 겹으로 막음. 안 고른 것: 서버만(앱 캐시가 남음) |
| A2 | C1 `parentIdx`를 누를 수 없는 A11Y 글자 칸에도, 누를 수 있는 A11Y 칸은 null | C3 지도 규칙 0.2.0(글자 칸은 부모를 짚음)과 같게. 0.11.0까지 A11Y는 늘 null이라 앱이 부모를 적으면 계약 검사에서 떨어졌음. OCR 칸 규칙은 그대로 |
| A3 | refresh만 5초 기다림 + 같은 표로 1번 다시(C4 `refresh_wait`) · 그 뒤 실패는 로그인 화면 말고 안내 시작 | 10초 기다리면 다시 보낸 요청이 유예 10초 뒤에 닿아 도난으로 보고 표를 모두 끊을 수 있었음. 유예는 10초 그대로 |

- **12/19 보충** · C1은 새 표 발급과 유예 기록을 같은 트랜잭션에서 커밋한 뒤 대기 중인 요청이 결과를 다시 읽어요. 서로 다른 계정 서버로 동시에 요청했을 때 한 쌍만 발급되는지 연동 시험에서 확인해요.
- **12/19 보충** · C3은 쿼리 `appVersion`을 지도 판정에 쓰고 `ETag`에 넣을 때만 인코딩해요. 버전명에 공백이나 따옴표가 있는 예시를 추가했어요.
- **예시**: `examples/korail/` ok28(A11Y 글자 칸 → 부모 버튼) · bad07을 「누를 수 있는 A11Y 칸에 parentIdx」로 바꿈(0.11.0의 bad07은 이제 맞는 요청) · `examples/account/` ok06 구글 성공 응답(TEAM-526 남은 일)

## C2 0.6.0 · C4 0.2.3: 바뀐 점 (12/16, 말하지 않은 값 · 앱 모름 · 모델 시간)
근거 = AI 파트 질문 5개(12/16, 준우님 AI-02 v3.4: LLM은 판단 정보만 돌려주고 Python이 C2 응답을 조립, 서버는 다시 검증) · 우석님 모두 「네」 · 우진님 할 일 8개. 고치지 않으면 값 없는 기차표 요청을 서버가 S6으로 거절해 12/18 1차 통합 시험이 막힘.

| # | 고친 것 | 고른 이유 · 안 고른 것 |
|---|---|---|
| O1 | `book_ticket` slot 다섯 개 모두 선택. 칸 없음 · null = 말하지 않음, 값이 있을 때만 형식(날짜 YYYY-MM-DD · 시간 HH:MM · 인원 1 이상 정수 · 출발 · 도착 빈 글자 아님) | 기능 명세 PLT-01 ③ · SFR-016 「말하지 않은 값은 되묻지 않음」. 값은 대상 앱 화면에서 어르신이 고름. 안 고른 것: 출발 · 도착만 필수(SFR-016과 다름) |
| O2 | `goal.package` 조건부 null: 출력 `clarify` + `missing`에 `package` · 입력 `clarifying` + `asked: package`. `/pick` 입력은 늘 글자 | 앱을 모르면 되물어야 하는데 0.5.0은 package 글자 필수라 넣을 값이 없었음. 안 고른 것: goal 전체 null(task · 들은 slot을 잃음) |
| O3 | `Meta.llm_latency_ms` 선택 칸(정수 또는 null), `latency_ms`는 AI 서비스 전체 그대로 | 느린 곳이 외부 LLM인지 AI 서비스 안(검증 · 조립)인지 나눠 보려고. LLM을 안 부르면 null. 이름 · null은 준우님 AI 서비스 구현(12/16 #앱)과 같게, 처음 안 `model_latency_ms`에서 바꿈 |
| O4 | `unresolved`는 필수 그대로 + 「지금은 늘 `[]`」 | 칸을 빼면 깨지는 변경. AI-02 v3.4에서 채우는 경우가 아직 없음 |
| O5 | 서버 호출 기록 규칙(C2 공통 규칙 · C4 `c2_call_log`) | 서버 호출 기록 코드가 아직 없음(main의 `guide-service` `AiClient`는 빈 경계). 규칙만 먼저 |

- **검사** S5는 slot 생략과 null을 같게 봅니다. 값에서 null로 바뀌면 remove, null에서 값이 생기면 add입니다. S6는 값이 있을 때만 형식을 검사합니다. S9는 package null 조건을, S10은 모델 시간이 전체 시간 이하인지 검사합니다. 단위 시험은 총 34개입니다.
- **앱을 되묻는 중 범위 밖 답을 받은 경우** `clarifying`에서 `asked: package`인 상태로 `out_of_scope`가 오면 입력 goal을 그대로 유지합니다. 이 경우에만 범위 밖 응답에서도 package가 null인 채로 남을 수 있습니다(S3 · S9).
- **예시** `examples/v060-ai/` 21개(정상 요청 6 · 정상 응답 7 · 오류 예시 8). ok01 값 없음 ready · ok02 날짜만 · ok03 앱 모름 clarify · ok04 앱 대답 · ok05 값 없는 pick · ok06 모델 안 부름 · ok07 앱을 되묻던 중 범위 밖 답에 입력 goal 유지 / bad01 ready + package null · bad02 clarify인데 missing에 package 없음 · bad03 날짜 형식 · bad04 시간 · 인원 형식 · bad05 pick package null · bad06 LLM 시간 > 전체 · bad07 LLM 시간 음수 · bad08 앱을 되묻던 중 범위 밖 답에 goal 변경

## C2 0.5.0 · C1 0.11.0: 바뀐 점 (12/10, 막힌 화면 · TBD-42 · SFR-052)
근거 = AI 파트 C2 수정 요청(12/10): 품절 · 마감 · 결제 실패 같은 막힘은 어르신이 말하지 않아도 화면에서 생기고, 그 화면을 보는 건 `/pick`. `/intent`의 `out_of_scope`는 「이번 말만 건너뜀」이라 뜻이 안 맞음.

| # | 고친 것 | 고른 이유 · 안 고른 것 |
|---|---|---|
| B1 | C2 `PickOutput.blocked { reason, message }` 선택 칸, 있으면 `action: UNKNOWN`(스키마로 검사) | 요청 그대로. 모양은 `out_of_scope`와 같게 |
| B2 | C1은 `STOP` + 새 reason `SCREEN_BLOCKED` + `blocked`(reason 대문자), **세션 유지** · 화면이 바뀌면 다시 `next` | 매진이면 뒤로 가서 다른 열차를 고르면 되니 안내를 끝내지 않음(`USER_DECLINED`와 같은 이어짐). 안 고른 것: `ASK`(채울 slot이 없음) · 안내 끝(처음부터 다시 말해야 함) |
| B3 | `payment_failed`는 C1 `blocked`로 안 넘기고 **C4 결제 실패 규칙과 같은 `ASK`**「결제가 안 됐어요. 다시 해 볼까요?」 | 12/4 실측 규칙(`failure_phrases`)과 AI가 같은 화면에 다른 안내를 주지 않게. 규칙이 먼저 잡으면 AI를 안 부름 |
| B4 | message 30자(TBD-16) · 서버 금지 말 검사, 못 넘으면 reason별 기본 문구(설정값) | — |

- **맞출 것**: reason 이름(AI 파트 제안, [안]) · 앱 막힘 안내 모양(앱 파트) · 결제 실패를 `ASK`로 합치는 것(AI 파트 확인)
- **예시**: `examples/korail-ai/` ok11 매진 · bad10 blocked + TAP / `examples/korail/` ok27 STOP + SCREEN_BLOCKED · bad10 GUIDE + SCREEN_BLOCKED · bad11 message 30자 넘음

## C1 0.10.0 · C4 0.2.1: 바뀐 점 (12/9, 간편 로그인 3방식)
근거 = 해원님 SFR-006(12/9 밤): 카카오 · 네이버 · 구글 간편 로그인만, 아이디 · 비밀번호 가입 없음, 가입 때 이름만 받음(휴대폰 안 받음). 기준선 전 PM 결정이라 변경 요청 번호 없음 · 워크스페이스 결정 로그 「가입」.

| # | 고친 것 | 고른 이유 · 안 고른 것 |
|---|---|---|
| L1 | 간편 로그인은 사업자마다 주소(`/naver` · `/google`), 카카오 주소 그대로 | 한 주소 `/v1/auth/social` + provider 칸은 이미 있는 `/v1/auth/kakao`를 바꿔야 해서 안 고름. 정문 규칙 `/v1/auth/*` → 계정은 그대로라 인프라 변경 없음 |
| L2 | 구글은 접근 토큰이 아니라 **ID 토큰**(JWT)을 받아 서버가 서명 확인 | 구글 안드로이드 로그인이 주는 값 · 구글 서버를 부르지 않아도 됨 |
| L3 | `KAKAO_AUTH_FAILED`는 그대로 두고 네이버 · 구글은 새 `SOCIAL_AUTH_FAILED` | 이름을 바꾸면 이미 만든 코드가 깨짐 |
| L4 | **호칭용 이름(「이름 + 님」)은 앱 가입 화면에서 받아 폰에만** 저장, 서버 주소 · 칸 없음 | 서버가 이름을 안 가져 개인정보가 가장 적음 · 12/4 「설정 = 폰에만」과 같은 원칙(12/9 우석님). 안 고른 것: 계정 서비스 저장(폰을 바꿔도 남지만 탈퇴 때 지울 정보가 늘어남) · 간편 로그인 프로필 이름(사업자마다 동의 항목 · 실명 아닐 수 있음) |

- **이번에 안 넣은 것**: 같은 사람이 다른 간편 로그인으로 가입할 때 계정 잇기(TBD-60, 미정) · 네이버 · 구글 연결 끊기 알림(확인 필요, IF-19) · 용어 「출입증 → 토큰」(해원님 용어 규칙, 파일 전체를 따로 한 번에)
- **예시**: `examples/account/` ok05 네이버 · ok06 구글 · fail01 구글 확인 실패 · bad04 구글 주소에 카카오 칸

## C1 0.9.0 · C2 0.4.0 · C3 0.3.0 · C4 0.2.0: 바뀐 점 (12/7, 업무 5.4.3)
원본 = 팀장 문안(12/6, 워크스페이스 5.4.3 댓글 3개). 넣은 칸 · 값은 문안 그대로이고, **문안과 다르게 한 곳**만 아래에 적어요(판정 = 이 PR의 파트장 셋).

| # | 문안 | 이 PR | 이유 |
|---|---|---|---|
| D1 | C4-1 `snapshotId` = 「틀 변화 때만 새 값」 | **새로 물을 때마다 새 값**, `WAIT` · `NEED_IMAGE` 다시 보내기만 같은 값. 틀이 같은지는 `frameSig`로 | 같은 틀에서 글자만 바뀐 두 물음의 늦은 답이 섞이지 않게(F10). ADR-07 확인 의견(12/7) |
| D2 | C1-9 `NO_AI_CONSENT` = GUIDE · PICK_BY_USER | + `choices`(결정 모델이 두 곳으로 좁힘) · intent `ASK`(못 알아들음) | 미동의 분의 말을 못 풀 때 답 모양이 없었음. C4 `no_ai_consent_response` 표 |
| D3 | C3-3 support 넷 · 판정 원본 = 운영 표 | + `CHECKING` + `retry_after_ms` + `reason`(읽어 줄 이유) · 답하는 곳 = **안내**(운영 DB 표를 읽음) | 표에 없는 앱의 답이 없었음 · 어르신 요청 길이라 운영이 죽어도 답하게. ADR-18 확인 의견 |
| D4 | (문안에 없음) | C4 `rid_masked: false` | rid는 틀 서명 · 학습 캐시 키라 가리면 못 씀. 사용자 정보가 든 ID만 폰이 null |
| D5 | C1-13 `goal` = task · slots | 그대로 + 응답 `sessionId`(새 세션을 열었을 때만) | 새 세션 번호를 앱에 알릴 칸이 없었음 |
| D6 | C1-14 steps = frameSig · 누른 칸 틀 정보 · 결과 · ms | 틀 정보 = role · cls · rid · `region`(TOP · MIDDLE · BOTTOM) · 결과에 `ASKED` · `GAVE_UP` 더함 [안] | 좌표 대신 세 칸 · ADR-08 「되묻기 답 · 포기」를 담으려고 |
| D7 | ADR-13 확인 의견에선 사진 한도 2.5MB | **문안대로 2MB** | 12/7 우석님 결정 |
| D8 | (문안에 없음) | `STOP` + `RISK_SCREEN` 뒤 다시 `next` = **보호 화면을 벗어난 게 확인될 때만**(옛: 화면이 바뀌면). `USER_DECLINED`는 그대로 | 1.9.15 팀 합의(12/7, 앱 파트): 인증 대기 `WAITING_AUTH`는 계약대로 `RISK_SCREEN`일 때만 들어가고, 화면 바뀜은 재개 확인 신호로만 씀 |
| D9 | (문안에 없음) | C4 `c2_errors`의 504 `MODEL_TIMEOUT` 줄 = **같은 작업 다시 안 부름 → next `PICK_BY_USER` · intent `ASK` + `AI_RETRY_EXHAUSTED`**(옛: 끊지 않고 기다림 · `WAIT` + `AI_TIMEOUT`). 8초 `WAIT` + `AI_TIMEOUT`은 서버 시계 규칙으로만 | C2 0.4.0 · C4 `job_deadline`과 어긋났음. 준우님 지적(12/9 디코) |

- **아직 확인 필요**: `external_ai: false`인데 결정 모델이 intent를 못 풀 때 C2 응답 모양(AI 파트) · `userContext` 모양(앱 · AI, ADR-19) · 최소 지원 판 · AI 한도 값(V-64) · 사진 크기(V-80)
- **CI**: 이 브랜치의 `harness.yml`엔 계약 검사가 없음(우진님 `test/5.1.3-contract-ci-actions`가 합쳐지면 돎). 로컬 검사는 아래 「검사」 전부 통과

## C3 0.2.0: 바뀐 점 (12/4)
| # | 고친 것 | 근거 |
|---|---|---|
| 1 | 선택자 `text` · `text_has` · `text_not_has`와 화면 판별 `tokens`의 「글자」 = C1 `Element.text`, 비어 있으면 `desc` | 코레일 첫 화면 누르는 칸 이름이 desc에만 있음(「출발역 서울 선택됨」 · 「가는날, … 버튼」 · 「인원, 어른 1명, 버튼」), 준우님 11/25 녹화도 「출발역선택」 = content-desc |
| 2 | 글자가 맞은 칸이 `parentIdx`(C1 0.8.0)를 가지면 짚는 칸 · role은 부모 | 「열차 조회」 글자 칸은 `clickable=false`, 누르는 건 부모 View |
| 3 | 새 선택 칸 `text_not_has` | 「출발역」만 찾으면 「출발역과 도착역 바꾸기」도 잡힘(준우님 양식 작업 메모) |
| 4 | ⚠ `Edge.scroll` `DOWN/UP` → `NEXT/PREV` | C1 · C2 `scroll.dir`와 이름 하나로. 예시 · 양식에 실제 SCROLL 선이 아직 없어 바꿔도 깨지는 곳 없음 |
| 5 | 예시 `ok01-korail-map.json` K1_MAIN: `required_text` 「어디로 떠나볼까요?」 · tokens `TEXT:` 3개(준우님 양식 그대로) · 출발 · 도착 · 날짜 · 인원 · 열차 조회 선택자를 실제 글자로 · 「열차 조회」 영역 bottom → main | 12/4 `lab/api_walk/korail/k01_home` · 준우님 양식 K1_MAIN(스키마 · M1 ~ M7 통과) |
- 남은 것(정하지 않음): 이미 고른 값 건너뛰기(`skip_if` 없음) · `min_margin` null 판정 · 1 · 2위 점수 기록 · 「어디까지(도착 지점)」 칸 위치 — 준우님과

## C1 0.8.0 · C2 0.3.0: 바뀐 점 (12/4 폰 실측, 근거는 PR 설명)
모두 **선택 칸 · 설명 · 새 값 더하기**라 `/v1` 그대로예요(C2 `action` 새 값은 서버가 먼저 받을 수 있어야 함).
| # | 고친 것 | 실측 근거 |
|---|---|---|
| 1 | `Element.enabled`(없으면 true) · `checked`(체크 칸만) · `scrollable` | 회색 버튼: 코레일 「예매」 · 「N원 결제」 · 「로그인」, 배민 「담기」 · 「주문하기」, 카톡 「전송」. 코레일 결제 동의는 체크 표시가 없어 결제 버튼 `enabled`로만 앎 |
| 2 | `Element.parentIdx`(OCR 칸만, A11Y 칸이면 스키마로 막음) → 서버는 target에 버튼 idx | 코레일 열차 목록 버튼 5개 접근성 글자 0 |
| 3 | next `ASK` + `ask`(intent와 같은 `Ask`), 대답은 intent로. ASK면 target · scroll 없음 | 배민 필수 소스 안 고름 · 코레일 창측/내측 |
| 4 | `screen.elements` 설명: 넓이 0 · 화면 밖 칸은 앱이 뺌 / 접근성에 없는 버튼은 OCR 칸(`clickable: true`)으로 보내고 target이 될 수 있음 | 배민 장바구니 화면 밖 칸 30여 개 · OCR 칸 target은 접근성에 없는 버튼 대비책(배민 「N원 담기」는 uiautomator에만 없고 우리 시험 앱 접근성엔 있음, 12/4 G16 확인) |
| 5 | C2 `Candidate` 같은 칸(`parent_idx`) · `PickOutput.action: ASK` + `ask` | 위 1 ~ 3을 AI가 보고 판단 |
| 6 | C4 가릴 숫자 모양 목록 · 안 가릴 것(날짜 · 시각 · 금액 · 열차 번호) | 문구가 넓어 앱마다 다르게 가릴 수 있음 |
| 6-2 | **다른 앱이 앞에 있을 때(G4)**: C4 `handoff_packages`(카카오페이 웹 · 카카오페이 앱 · 삼성 지문 창) · `return_phrases` · `other_app_response`. 거쳐 가는 앱 = 평소처럼 판단, 지문 창 = `SELF_INPUT`(안내 글자), 「돌아가 주세요」 · 그 밖의 앱 = next `OPEN_APP` + `app.package`(목표 앱, `source: RULE`). 뒤로 가기는 안 짚음. next `OPEN_APP`이면 `app` 필수 · target · scroll 없음 | 코레일 결제 · 카톡 송금 package 3번 바뀜 · 「주문 화면으로 돌아가주세요」 · 뒤로 가기로 결제 실패 |
| 6-3 | **남의 글 · 잔액 · 이름 가리기(G8 · G14)**: C4 `others_text_masked`(카톡 rid `message` · `lastMessage` → `[대화 N자]`, 그 줄 desc 안 같은 글도 · 배민 desc 「별점 」 → `[리뷰 N자]`) · `long_text_cap`(60자 넘으면 앞 20자 + `…(N자)`) · `balance_masked`(「잔액」 금액 → `[잔액]`) · `names`(보냄 · 저장 · 로그 안 함) · `screen_text_stored_on_server: false`. 새 검사 `tools/check_privacy.py`(P1 ~ P3, `expect: privacy_fail`) | 카톡 채팅 목록 미리보기 최대 500자 · 말풍선 501자 · 배민 리뷰 원문 · 카카오머니 잔액 |
| 6-4 | **결제 실패 · 긴 목록 · 되돌릴 수 없는 삭제(G13 · G15 · G18)**: C4 `failure_phrases` · `payment_failed_response`(next `ASK` 다시 할지, `source: RULE`, 저절로 다시 결제 안 함) · `list_scroll`(5번 · 끝 판정 → 이름 찾기면 `ASK`, 아니면 `PICK_BY_USER`) · `confirm.kind` + `REMOVE`(C4 확인 뒤 짚기에 한 줄). C4 stop/self_input 문구: 키 글자만 없는 비밀번호 판(카카오페이)은 self_input | 코레일 결제 실패 창 · 카톡 친구 가상 목록 · 배민 수량 1 「삭제」 확인 창 없음 · 카카오페이 비밀번호 판 |
| 6-5 | **작은 빈칸(G5 · G6 · G7 · G9 · G10)**: refresh 같은 표 10초 안 다시 → 방금 준 답 그대로(C4 `refresh_reuse_grace`), 그 뒤면 도난 → 표 모두 끊음 · 카카오 확인 늦으면 같은 카카오 토큰 한 번 다시 OK / feedback 401 → refresh 뒤 한 번만 · end 뒤 · 세션 없음 → 202 받고 버림 / 시작 전 「아니요」 → `ASK` QUESTION(같은 세션 · AI 안 부름) / `Element.text` · `desc` 최대 300자 · 제어 문자 지움 · `IntentInput.text` maxLength 500(설명에만 있던 것을 스키마로) · 본문 256KB 넘으면 ⚠ **새 오류 413 `PAYLOAD_TOO_LARGE`**(intent · next, 앱은 400처럼) · C4 `request_limits` / 429 · 503에 `Retry-After`(초) 헤더, 없으면 10초 | 표 B 빈칸 10칸 중 나머지(②feedback · ③④refresh · ④kakao · ⑥feedback · ⑦intent NO · ⑧feedback · ⑨크기) · 배민 가게 소개 desc 272자 |
| 6-6 | **계정 주소 3개(12/4 우석님 「지금 넣기」)**: `POST /v1/auth/logout`(출입증 없이 새로 받기 표로 확인, 모르는 표도 204) · `GET` · `PUT /v1/account/consents`(항목 `AI_OVERSEAS_TRANSFER` · `ROUTE_SHARE` · `UTTERANCE_STORE` + `termsVersion`, 보낸 항목만 바꿈, 원문 저장 철회 = `utterance_log` 바로 지움) · `DELETE /v1/account`(204 · 여러 번 같음 · **카카오 연결 끊기도 부름**, 안 되면 할 일 표). 새 오류 코드 없음. 설정(`/v1/account/settings`)은 서버에 둘지(B2) 정한 뒤 | API 명세표 v1.1 미결 「계정 주소 4개」 · 보안 뼈대 「카카오 연결 끊기 추천: 부름」 |
| 6-7 | **새 이유 `NO_AI_CONSENT`(STOP)**: AI 국외 전송 동의가 없으면 intent(와 AI가 필요한 next)는 `STOP` + `NO_AI_CONSENT` → 앱은 동의 화면, 안내 끝. 서버는 AI 부르기 전 DB 최신 동의 확인. **설정(호칭 · 글씨 · 소리)은 폰에만** → `/v1/account/settings` 안 만듦(12/4 우석님) | 팀장 원칙 「개인화 정보는 폰에만」 · 말 해석도 AI라 동의 없이는 안내 불가 |
| 7 | 예시: `korail/ok18`(좌석 1개 · 예매 회색) · `ok19`(열차 OCR + parentIdx) · `ok20`(지문 창) · `ok21`(돌아가 주세요 → OPEN_APP) · `ok22`(다른 앱) · `bad08`(next OPEN_APP인데 app 없음) · 새 `kakao/`(ok01 채팅 목록 가림 · ok02 송금 잔액 가림 · ok03 목록 끝 → ASK · bad01 대화 원문 · bad02 잔액 원문) · `korail/ok23`(결제 실패 → ASK) · `baemin/ok03`(CONFIRM REMOVE) · `korail/ok24`(시작 전 아니요) · `ok25`(refresh 다시 보내기 = 같은 답) · `ok26`(AI 동의 없음 → STOP NO_AI_CONSENT) · `bad09`(칸 글자 301자) · `bad06`(next ASK인데 ask 없음) · `bad07`(A11Y 칸에 parentIdx) · 새 `baemin/`(ok01 next ASK 소스 · ok02 담기 켜짐) · 새 `baemin-ai/`(ok01 pick ASK · bad01) · 새 `account/`(로그아웃 · 동의 처음 · 처음 상태 · 원문 저장 철회 · 틀린 예시 3) | — |
- 합친 것: PR #9의 016165b(C1 0.6.1 · C2 0.2.2)를 이 브랜치에 합침. 충돌 3곳은 둘 다 살림(상태 표 GUIDE = next · intent 나눔 + `tapPolicy`)

## C1 0.7.0: 0.6.0에서 바뀐 점 (12/3 밤 팀 확정 · 우진님 인프라 리뷰)
아직 머지 전 초안이라 `/v2` 없이 판만 올려요. ⚠ = 깨지는 변경
1. ⚠ **인증 주소**: `POST /v1/auth/device`(기기 출입증) 지움 → **`POST /v1/auth/kakao`**(② 계정 서비스, 요청 `kakaoAccessToken` · `appVersion` → 응답 `accountId` · `accessToken` · `refreshToken` · `expiresIn`) · **`POST /v1/auth/refresh`**(요청 `refreshToken` → 새 `accessToken` + 새 `refreshToken`, 쓸 때마다 바꾸고 옛것 폐기). 두 주소만 출입증 없이 부름. 기간(추천 1시간 · 30일)은 미확정이라 `expiresIn`만
2. **오류 코드 2개 새로**: 401 `KAKAO_AUTH_FAILED`(카카오 토큰 확인 실패) · 401 `REFRESH_INVALID`(새로 받기 표 만료 · 이미 씀) → 둘 다 카카오 로그인부터 다시. 카카오 장애는 503 `SERVER_BUSY`(다시 해도 됨)
3. **401 `AUTH_EXPIRED` 뒤**: refresh → **같은 `requestId`로 같은 동작 다시**. `fail06` 설명 고침
4. ⚠ **새 상태 `CONFIRM`(확인 뒤 짚기, `next`에서만)**: `target`(아직 강조 안 함) + `confirm`{`confirmId` · `say` · `kind`(`PAY` · `ORDER` · `BOOK` · `AGREE` · `TRANSFER` · `LOGIN`) · `amount`? · `recipient`?(TRANSFER면 둘 다 필수) · `expiresInMs`?}. intent 응답은 `CONFIRM` 못 씀(스키마로 막음)
5. **`next` 요청 `confirmation`{`confirmId`, `answer`: `YES` · `NO`}**: 대답을 들은 뒤 지금 화면을 다시 읽어 새 `snapshotId` · 새 `requestId`로
6. **「네」 뒤 대조**: 서버가 확인 때 기억한 대상 칸 글자 · 역할 · 금액 · 받는 사람 · 화면 지문이 지금 화면과 모두 같을 때만 `GUIDE` + `tapPolicy: CONFIRM_THEN_GUIDE` + `confirmedId` / 다르면 다시 `CONFIRM`(새 `confirmId`) + 새 이유 **`CONFIRM_CHANGED`** / `NO`면 `STOP` + 새 이유 **`USER_DECLINED`**(세션 유지) / `confirmId` 없음 · 이미 씀 · 만료(2분)면 처음처럼 `CONFIRM`(이유 없음)
7. **짚기 단계는 `source`와 상관없이**(`MAP` · `AI` · `RULE`): 지도에서 찾은 버튼도 AI와 똑같이 검사(우진님 리뷰). 설명에 C4 `tap_policy` ↔ C1 응답 표
8. **GUIDE에 `tapPolicy`**(`GUIDE` · `CONFIRM_THEN_GUIDE` · `SELF_INPUT`, 기본 `GUIDE`) · `confirmedId`. 이름은 C4 `tap_policy` 키와 같게(`check_common.py`가 대조). `SELF_INPUT` = 비밀번호 · 카드 번호 · 인증번호 칸만 짚고 앱이 자동완성 · 지문
9. ⚠ **`STOP` + `RISK_SCREEN` 뜻 좁힘**: 「예매 · 결제 · 로그인 · 인증 화면」 → **글자를 못 읽는 보안 화면만**(보안 키패드 · 캡처 막힌 화면). 예매 · 결제 · 로그인은 `CONFIRM`. 0.4.0 3번을 바꿈
10. **입력 칸 `Element.filled`**(선택): 로그인 · 결제 화면 입력 칸 · 비밀번호 · 카드 · 인증번호 칸은 값 대신 이것만, 보내면 `text`는 null(스키마로 막음). 칸 이름(힌트)은 `desc`에
11. 시간 표에 「확인 유효 2분」(설정값)
12. 예시: `ok01-auth` → `ok01-auth-kakao` · 새 `ok13-auth-refresh` · `ok07-next-reserve`를 STOP → **CONFIRM(BOOK, source MAP)** · 새 `ok14-next-reserve-yes` · `ok15-next-login-password`(SELF_INPUT · filled) · `ok16-next-pay-confirm`(PAY 28,600원, source AI) · `ok17-next-pay-yes` · `fail12-next-pay-changed`(57,200원 → CONFIRM_CHANGED) · `fail13-next-pay-no`(USER_DECLINED) · `fail14-next-secure-screen`(RISK_SCREEN) · `fail15-auth-kakao-failed` · `fail16-auth-refresh-invalid` · 틀린 예시 `bad04`(CONFIRM인데 confirm 없음) · `bad05`(filled + text 값). `ok08` requestId만 뒤로. 토큰 값은 모두 `fake-...`
13. ⚠ 석주님 확인: 폰 지도로 안내하다 확인 뒤 짚기 칸(C3 `risk: CONFIRM`)에 닿으면 **강조 전에 서버 `next`를 불러** `CONFIRM`을 받기로 적음(폰 혼자 확인하지 않음 — 금액 · 받는 사람 대조를 서버 한 곳에서)

- 설명만 고침(칸 · 값 변경 없음): C4 `sensitive` 주석의 「다음 판」 두 곳 → C1 0.7.0 기준 · C2 `/ai/v1/intent` 설명의 「위험 화면 = STOP」 문장 → 「확인 뒤 짚기(CONFIRM) · 보안 화면만 STOP」
- C4 `c2_errors`의 `INTERNAL_ERROR`(AI 서비스 코드 예외) 줄을 C2에 맞춤: 「retryable이면 1번 · F14 · WAIT」 → **「다시 안 함 · 경보 · 회로 차단 횟수에 셈 · F7」, next = `PICK_BY_USER` · intent = `ASK` · `AI_UNAVAILABLE`**(같은 입력이면 같은 오류라서. F14는 안내 서버 자체 오류 = C1 HTTP 500). 준우님 실패 · 타임아웃 ADR 리뷰 중 발견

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

