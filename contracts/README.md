# contracts/ · 파트 사이 계약 원본

여기 있는 파일이 **폰 앱 · 서버 · AI가 주고받는 모양의 유일한 원본**이에요. 코드 · Swagger 화면 · 문서가 이것과 다르면 이 파일이 맞아요.

| 파일 | 계약 | 주인 · 승인 | 상태 |
|---|---|---|---|
| `c1-app-server.openapi.yaml` | C1 폰 앱 ↔ 서버 (카카오 로그인 · 시작 · 다음 · 결과 · 끝). 0.7.0: 카카오 인증 · 확인 뒤 짚기(`CONFIRM`) · STOP은 못 읽는 보안 화면만 · 0.9.0: 사진 요청 · 사용 기록 · 앱 판 | 김우석 · 송석주 | 0.16.1 초안 (로그인 4방식 · 휴대폰 문자 인증 · 민감 화면 기다림) |
| `c2-server-ai.openapi.yaml` | C2 서버 ↔ AI (의도 파악 · 칸 고르기 · 처음 보는 화면 분석) | 김우석 · 박준우 | 0.6.4 초안 |
| `c3-connectome.schema.json` · `c3-maps.openapi.yaml` | C3 커넥톰 지도 파일 모양 · 지원 앱 목록 · 지도 내려받기 · 앱 지원 단계 | 박준우 · 송석주 | 0.6.4 초안 |
| `examples/korail-map/` | C3 코레일 예매 지도(설명용, 「예매」는 확인 뒤 짚기 · 결제 화면은 WAIT · 도착역 목록 밖이면 아래로 넘기기) + 틀린 지도 9개 | | |
| `c4-common.yaml` | C4 공통 상태 · 오류 코드 · 시간 한도 · 민감 화면 · **C2 오류 → C1 응답 짝** · 하위 호환 · AI 한도 | 파트장 세 분 | 0.2.10 초안 |
| `examples/korail/` | C1 코레일 예매 정상 · 실패 · 틀린 예시 102개 (`manifest.json`에 어느 API의 무엇인지) | | |
| `examples/korail-ai/` | C2 코레일 정상 · 실패 · 틀린 예시 37개 | | |
| `examples/kakao-list-ai/` | C2 목록 slot(카톡 `recipient`) 변경 정상 · 틀린 예시 9개 (AI-02 규칙 14) | | |
| `examples/baemin/` | C1 배민 메뉴 옵션(next 되묻기 · 담기 · 삭제 확인) 예시 6개 (0.8.0) | | |
| `examples/baemin-ai/` | C2 배민 pick ASK 예시 3개 (0.3.0) | | |
| `examples/kakao/` | C1 카톡 예시 8개(가리기 · 목록 끝, 틀린 예시 2) (0.8.0) | | |
| `examples/account/` | C1 로그인 · 로그아웃 · 동의 예시 26개(틀린 예시 7). 0.13.0: 휴대폰 문자 인증 11개 | | |
| `examples/v090/` | C1 0.9.0 새 칸 예시 23개: 사진 요청 한 바퀴 · 사진 못 보냄 · LEARN · choices · scroll AUTO · 미동의 GUIDE · goal로 다시 열기 · AI 한도 · traces 두 번 · 413 · 426 · 틀린 예시 4 | | |
| `examples/v040-ai/` | C2 0.4.0 예시 12개: analyze 요청 · 응답 · label · does 후보 · alt_pick · DONE · external_ai false · user_context · 틀린 예시 3 | | |
| `examples/v060-ai/` | C2 0.6.0 예시 18개: 값 없는 book_ticket ready · 앱 모름(package null) clarify · 값 없는 pick · llm_latency_ms · 틀린 예시 7 | | |
| `examples/apps/` | C3 0.3.0 `GET /v1/apps/{package}` 예시 7개(지원 단계 다섯 · 틀린 예시 2) | | |
| `examples/scenarios.md` | 확인 장면 8개 — C1 · C2 예시를 이어 읽는 순서 | | |
| `tools/check_semantics.py` | C2 뜻 검사 S1 ~ S10 (모양으로 못 잡는 규칙, 서버 의미 검사와 같은 규칙) | | |
| `tools/test_check_semantics.py` | 뜻 검사 S5(목록 · 같은 slot 여러 변경) · S6 · S8 · S9 · S10 단위 시험 28개 | | |
| `tools/check_map.py` | C3 지도 모양 + 뜻 검사 M1 ~ M9(없는 화면 · STOP · WAIT 화면에서 짚기 · 확인 없이 결제 화면으로 들어가기 · 모르는 빈칸 · 경로 끊김 · 확인 단계 말풍선 빼기 등). 발행 전 운영도 같은 규칙 | | |
| `tools/check_common.py` | C1 · C2와 C4의 상태 · 이유 · 오류 코드 · 짚기 방식(`tapPolicy`) · 헤더 · 시간 상한 비교, C3 오류 코드, C1 · C3 응답별 `X-Trace-Id` 참조 검사(C1은 0.16.1부터) | | |
| `tools/check_privacy.py` | C1 요청 예시가 C4 가리기(긴 글 · 잔액 · 리뷰)를 지키는지 P1 ~ P3 (0.8.0) | | |
| `CHANGELOG.md` | 판 번호 · 바뀐 것 · 승인 | | |

## 바꾸는 법
1. 계약 파일 고치기 → `CHANGELOG.md` 한 줄 → 예시도 맞게
2. PR → 해당 파트장 승인 → 머지. 그다음 코드
3. 깨지는 변경은 `/v2`

## 검사 (이 PC에서 확인함 · CI에 붙일 명령)
```bash
# 1) 문법 · 규칙 (Redocly CLI 2.87.0으로 확인)
npx -y @redocly/cli@2.87.0 lint --config contracts/redocly.yaml contracts/c1-app-server.openapi.yaml contracts/c2-server-ai.openapi.yaml contracts/c3-maps.openapi.yaml

# 2) 예시가 계약 모양과 맞는지 (모르는 칸 · 빠진 필수 칸 · 틀린 값)
pip install pyyaml jsonschema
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
python contracts/tools/check_semantics.py contracts/examples/korail-ai
python contracts/tools/check_semantics.py contracts/examples/kakao-list-ai
python contracts/tools/check_semantics.py contracts/examples/v060-ai
python contracts/tools/test_check_semantics.py

# 2-2) C1 · C2 · C3 값이 C4 공통과 같은지
python contracts/tools/check_common.py contracts

# 2-3) C3 지도 파일 (모양 + 뜻)
python contracts/tools/check_map.py contracts/c3-connectome.schema.json contracts/examples/korail-map

# 3) 깨지는 변경 막기 (oasdiff, Go 도구라 Docker로. 아직 이 PC에서 안 돌려 봄: 확인 필요)
docker run --rm -v "$PWD:/w" tufin/oasdiff breaking /w/base.yaml /w/contracts/c1-app-server.openapi.yaml --fail-on ERR
```
- 앱 · AI 쪽: 이 파일로 모델 클래스를 만들거나(OpenAPI Generator 등) `examples/`의 JSON으로 시험해요
- 12/7부터: 계약대로 답하는 가짜 서버(Prism)로 서버 없이도 앱 개발 가능
