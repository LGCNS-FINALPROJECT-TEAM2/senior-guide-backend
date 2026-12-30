# contracts/ · 파트 사이 계약 원본

여기 있는 파일이 **폰 앱 · 서버 · AI가 주고받는 모양의 유일한 원본**이에요. 코드 · Swagger 화면 · 문서가 이것과 다르면 이 파일이 맞아요.

**검사 기준**은 현재 체크아웃한 계약 파일입니다. C1~C3 API는 각 파일의 `info.version`, C4는 `version`을 확인하세요. [변경 기록](CHANGELOG.md)에서 버전별 차이를 볼 수 있습니다.

12월 10일 첫 연동 기준(`070979c`)은 C1 0.11.0 · C2 0.5.0 · C3 0.3.0 · C4 0.2.2입니다. C1은 카카오·네이버·구글 로그인과 진행 불가 안내를 포함하며 코레일 예시는 85개입니다.

## 초안별 파일 안내

| 파일 | 계약 | 주인 · 승인 | 기록된 버전 |
|---|---|---|---|
| `c1-app-server.openapi.yaml` | C1 폰 앱 ↔ 서버 (카카오 로그인 · 시작 · 다음 · 결과 · 끝). 0.7.0: 카카오 인증 · 확인 뒤 짚기(`CONFIRM`) · STOP은 못 읽는 보안 화면만 · 0.9.0: 사진 요청 · 사용 기록 · 앱 판 | 김우석 · 송석주 | 0.18.0 초안 (12/24 확정 초안: 외부 AI 동의 필수 · 꺼짐 STOP · 못 읽음 503 · 강조 0.9 이상 · choices 없음 + 옛 PR #17 · 우진님 2:33 · no_installed_app) |
| `c2-server-ai.openapi.yaml` | C2 서버 ↔ AI (의도 파악 · 칸 고르기 · 처음 보는 화면 분석) | 김우석 · 박준우 | 0.7.1 초안 (`app_name` · PoolTimeout = `AI_BUSY`) |
| `c3-connectome.schema.json` · `c3-maps.openapi.yaml` | C3 커넥톰 지도 파일 모양 · 지원 앱 목록 · 지도 내려받기 · 앱 지원 단계 | 박준우 · 송석주 | 0.7.0 초안 (category 생략 금지 · 지도 파일 `c3/0.5.0`) |
| `examples/korail-map/` | C3 코레일 예매 지도(설명용, 「예매」는 확인 뒤 짚기 · 결제 화면은 WAIT · 도착역 목록 밖이면 아래로 넘기기) + 틀린 지도 10개(0.7.0 category 생략 포함) | | |
| `c4-common.yaml` | C4 공통 상태 · 오류 코드 · 시간 한도 · 민감 화면 · **C2 오류 → C1 응답 짝** · 하위 호환 · AI 한도 | 파트장 세 분 | 0.4.0 초안 |
| `examples/korail/` | C1 코레일 예매 정상 · 실패 · 틀린 예시 103개 (`manifest.json`에 어느 API의 무엇인지) | | |
| `examples/korail-ai/` | C2 코레일 정상 · 실패 · 틀린 예시 40개 | | |
| `examples/kakao-list-ai/` | C2 목록 slot(카톡 `recipient`) 변경 정상 · 틀린 예시 9개 (AI-02 규칙 14) | | |
| `examples/baemin/` | C1 배민 메뉴 옵션(next 되묻기 · 담기 · 삭제 확인) 예시 6개 (0.8.0) | | |
| `examples/baemin-ai/` | C2 배민 pick ASK 예시 3개 (0.3.0) | | |
| `examples/kakao/` | C1 카톡 예시 8개(가리기 · 목록 끝, 틀린 예시 2) (0.8.0) | | |
| `examples/account/` | C1 로그인 · 로그아웃 · 동의 예시 26개(틀린 예시 7). 0.13.0: 휴대폰 문자 인증 11개 | | |
| `examples/v090/` | C1 0.9.0 새 칸 예시 23개: 사진 요청 한 바퀴 · 사진 못 보냄 · LEARN · choices · scroll AUTO · 미동의 STOP(0.17.0) · goal로 다시 열기 · AI 한도 · traces 두 번 · 413 · 426 · 틀린 예시 7(0.17.0: 미동의 choices · frameSig 63자 · 사진과 못 보낸 이유 함께) | | |
| `examples/v040-ai/` | C2 0.4.0 예시 12개: analyze 요청 · 응답 · label · does 후보 · alt_pick · DONE · external_ai false · user_context · 틀린 예시 3 | | |
| `examples/v060-ai/` | C2 0.6.0 예시 21개(정상 요청 6 · 정상 응답 7 · 오류 예시 8). 값 없는 book_ticket ready · 앱 모름(package null) clarify · 값 없는 pick · llm_latency_ms · 앱을 되묻던 중 범위 밖 답 | | |
| `examples/v070-ai/` | C2 0.7.0 예시 6개: 목록 밖 앱 이름(`app_name`)으로 ready · 틀린 예시 3(task도 app_name도 없음 · 빈 app_name · pick에 app_name) · (0.7.1) 사진 분석 `/analyze` 정상 3 · 틀린 응답 2 · 400과 502 예시 7 | | |
| `examples/apps/` | C3 0.3.0 `GET /v1/apps/{package}` 예시 7개(지원 단계 다섯 · 틀린 예시 2) | | |
| `examples/scenarios.md` | 확인 장면 8개 — C1 · C2 예시를 이어 읽는 순서 | | |
| `tools/check_semantics.py` | C2 뜻 검사 S1 ~ S14 · `/analyze` A1 ~ A6 (모양으로 못 잡는 규칙, 서버 의미 검사와 같은 규칙) | | |
| `tools/test_check_semantics.py` | 뜻 검사 S5(목록 · 같은 slot 여러 변경 · 생략과 null) · S6 · S8 · S9 · S10 · S11(새 요청 되묻기) · S12(0.7.0 `app_name`) · A1 ~ A6(0.7.1 `/analyze`) 단위 시험 | | |
| `tools/check_map.py` | C3 지도 모양 + 뜻 검사 M1 ~ M10(없는 화면 · STOP · WAIT 화면에서 짚기 · 확인 없이 결제 화면으로 들어가기 · 모르는 빈칸 · 경로 끊김 · 확인 단계 말풍선 빼기 등). 발행 전 운영도 같은 규칙 | | |
| `tools/check_map_select.py` | C3 발행본 고르기 · 철회 재조회 예시(`examples/map-select/cases.json`): 200 · 304 · 404와 판 번호 | | |
| `tools/test_intent_change.py` | 안내 중 바꾸기 「네」 · 「아니요」 예시(korail ok38 · ok39)에서 도착역만 바뀌는지 비교 | | |
| `tools/check_common.py` | C1 · C2와 C4의 상태 · 이유 · 오류 코드 · 짚기 방식(`tapPolicy`) · 헤더 · 시간 상한 비교, C3 오류 코드, C1 · C3 응답별 `X-Trace-Id` 참조 검사(C1은 0.16.1부터) | | |
| `tools/check_retired.py` · `retired-phrases.yaml` | (12/22) **없앤 문구 검사**: 규칙을 바꿀 때 옛 문장을 목록에 한 줄 더하면, 계약 · 예시 · README에 다시 나올 때 실패. 옛 규칙 설명은 낫표 「…」 안에 쓰면 안 걸림. CHANGELOG는 안 봄 | | |
| `tools/check_privacy.py` | C1 요청 예시가 C4 가리기(긴 글 · 잔액 · 리뷰)를 지키는지 P1 ~ P3 (0.8.0) | | |
| `CHANGELOG.md` | 판 번호 · 바뀐 것 · 승인 | | |

C1 0.12.0에서는 누를 수 없는 접근성 글자 칸에도 `parentIdx`를 허용해요. `/v1/auth/refresh`는 5초 동안 답이 없으면 같은 표로 한 번만 재시도해요.

## 바꾸는 법
1. 계약 파일 고치기 → `CHANGELOG.md` 한 줄 → 예시도 맞게
2. PR → 해당 파트장 승인 → 머지. 그다음 코드
3. 깨지는 변경은 `/v2`

## 로컬에서 CI와 같은 검사 실행

CI 환경은 Node.js 22.23.2와 Python 3.12.16을 사용합니다. 저장소 루트에서 Python 가상 환경을 활성화한 뒤 아래 명령을 실행합니다. 모의 HTTP 시험에는 Docker Compose와 curl, jq가 필요합니다.

```bash
python3 -m pip install 'PyYAML==6.0.3' 'jsonschema==4.26.0'
bash contracts/tools/check_contracts.sh
bash contracts/tools/replay_korail_smoke.sh
```

계약 검사 스크립트는 C1·C2·C3의 OpenAPI 문법, 각 폴더의 `manifest.json`에 등록된 요청과 응답, C2 의미 규칙, C3 지도, C4 공통값과 개인정보 가리기 규칙을 확인합니다. 의도적으로 틀린 예시는 지정된 검사에서 오류가 검출돼야 통과합니다.

C2는 `contracts/examples/*-ai/`에 해당하는 모든 폴더에서 형식 검사와 의미 검사를 함께 실행합니다. 새 예시도 이 이름 규칙을 따르면 CI에 자동으로 포함됩니다. 각 폴더의 `manifest.json`에 파일을 등록하고, 의미 검사가 필요한 응답에는 대응하는 요청을 `pair`로 지정합니다. `expect: semantic_fail`인 예시는 반드시 같은 API의 요청과 짝을 이뤄야 합니다. C4에 AI 호출 기록 규칙이 있으면 C2의 전체 처리 시간과 외부 모델 호출 시간 필드가 C4에도 같은 이름으로 정의됐는지 확인합니다.

모의 HTTP 시험은 기존 `GET /guide` 응답과 코레일톡 `POST /v1/guide/next` 응답을 확인합니다. HTTP 200이어도 예시와 다른 버튼 번호를 돌려주면 검사에서 거절해야 합니다.

호환성 검사는 `OASDIFF=/path/to/oasdiff bash contracts/tools/check_breaking.sh <비교 커밋>`으로 실행합니다. oasdiff 1.41.0을 사용하며, 호환성 변경은 경고로 표시하고 설치·파일 읽기 등 도구 실행 오류는 실패로 처리합니다.

### Spring 연계 시 확인할 동작

- 확인 요청을 보낸 파드와 응답을 받는 파드를 바꿔 시험합니다. 결제 금액이 바뀌면 새 CONFIRM을 반환하고, 같은 확인 번호는 서버에서 한 번만 사용하도록 세션 상태를 갱신합니다.
- ALB 쿠키 고정을 끈 상태에서 WAIT 뒤 재요청을 다른 안내 파드로 보냅니다. 작업 소유권을 넘긴 뒤 예전 파드가 돌아와도 기존 응답이 새 결과를 덮지 않도록 소유권 또는 시도 번호를 응답 저장·갱신·해제 시 확인합니다. 새 AI 호출은 최초 15초 마감과 재호출 한도를 함께 적용합니다.
- 원문 저장 직전에 안내 DB 계정이 `account.consent_current` 뷰를 읽습니다. 같은 계정의 저장과 동의 철회는 DB에서 순서를 보장해야 합니다. 철회 완료와 동시에 늦게 저장을 시도해도 남은 원문이 없는지 별도 연계 시험으로 확인합니다.

## 개별 검사 명령

특정 예시만 확인할 때 아래 명령을 골라서 실행합니다. 전체 검사 범위는 `tools/check_contracts.sh`를 기준으로 합니다.

```bash
# 1) 문법 · 규칙 (Redocly CLI 2.87.0으로 확인)
npx -y @redocly/cli@2.87.0 lint --config contracts/redocly.yaml contracts/c1-app-server.openapi.yaml contracts/c2-server-ai.openapi.yaml contracts/c3-maps.openapi.yaml

# 2) 예시가 계약 모양과 맞는지 (모르는 칸 · 빠진 필수 칸 · 틀린 값)
python contracts/tools/check_examples.py contracts/c1-app-server.openapi.yaml contracts/examples/korail
python contracts/tools/check_examples.py contracts/c2-server-ai.openapi.yaml contracts/examples/korail-ai
python contracts/tools/check_examples.py contracts/c2-server-ai.openapi.yaml contracts/examples/kakao-list-ai
python contracts/tools/check_examples.py contracts/c1-app-server.openapi.yaml contracts/examples/baemin
python contracts/tools/check_examples.py contracts/c2-server-ai.openapi.yaml contracts/examples/baemin-ai
python contracts/tools/check_examples.py contracts/c1-app-server.openapi.yaml contracts/examples/kakao
python contracts/tools/check_examples.py contracts/c1-app-server.openapi.yaml contracts/examples/account
python contracts/tools/check_examples.py contracts/c1-app-server.openapi.yaml contracts/examples/v090
python contracts/tools/check_examples.py contracts/c2-server-ai.openapi.yaml contracts/examples/v040-ai
python contracts/tools/check_examples.py contracts/c2-server-ai.openapi.yaml contracts/examples/v060-ai
python contracts/tools/check_examples.py contracts/c3-maps.openapi.yaml contracts/examples/apps
python contracts/tools/check_privacy.py contracts/c4-common.yaml contracts/examples/korail contracts/examples/baemin contracts/examples/kakao
#    일부러 틀린 예시(manifest의 expect)는 검사가 잡아야 통과

# 2-1) C2 뜻 검사 (요청 · 응답 한 쌍: clarify.about ∈ missing · changes = 실제 차이 · pick ∈ 후보 등)
python contracts/tools/check_semantics.py contracts/examples/baemin-ai
python contracts/tools/check_semantics.py contracts/examples/korail-ai
python contracts/tools/check_semantics.py contracts/examples/kakao-list-ai
python contracts/tools/check_semantics.py contracts/examples/v060-ai
python contracts/tools/test_check_semantics.py

# 2-2) C1 · C2 · C3 값이 C4 공통과 같은지
python contracts/tools/check_common.py contracts
python contracts/tools/check_retired.py contracts

# 2-3) C3 지도 파일 (모양 + 뜻)
python contracts/tools/check_map.py contracts/c3-connectome.schema.json contracts/examples/korail-map
```
