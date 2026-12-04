# contracts/ · 파트 사이 계약 원본

여기 있는 파일이 **폰 앱 · 서버 · AI가 주고받는 모양의 유일한 원본**이에요. 코드 · Swagger 화면 · 문서가 이것과 다르면 이 파일이 맞아요.

| 파일 | 계약 | 주인 · 승인 | 상태 |
|---|---|---|---|
| `c1-app-server.openapi.yaml` | C1 폰 앱 ↔ 서버 (카카오 로그인 · 시작 · 다음 · 결과 · 끝). 0.7.0: 카카오 인증 · 확인 뒤 짚기(`CONFIRM`) · STOP은 못 읽는 보안 화면만 | 김우석 · 송석주 | 0.7.0 초안 |
| `c2-server-ai.openapi.yaml` | C2 서버 ↔ AI (의도 파악 · 칸 고르기) | 김우석 · 박준우 | 0.2.2 초안 |
| `c3-connectome.schema.json` · `c3-maps.openapi.yaml` | C3 커넥톰 지도 파일 모양 · 지원 앱 목록 · 지도 내려받기 | 박준우 · 송석주 | 0.1.0 초안 |
| `examples/korail-map/` | C3 코레일 예매 지도(설명용, 화면 9 · 선 15, 예매 · 결제는 확인 뒤 짚기) + 틀린 지도 5개 | | |
| `c4-common.yaml` | C4 공통 상태 · 오류 코드 · 시간 한도 · 민감 화면 · **C2 오류 → C1 응답 짝** | 파트장 세 분 | 0.1.0 초안 |
| `examples/korail/` | C1 코레일 예매 정상 · 실패 · 틀린 예시 60개 (`manifest.json`에 어느 API의 무엇인지) | | |
| `examples/korail-ai/` | C2 코레일 정상 · 실패 · 틀린 예시 37개 | | |
| `examples/kakao-list-ai/` | C2 목록 slot(카톡 `recipient`) 변경 정상 · 틀린 예시 9개 (AI-02 규칙 14) | | |
| `examples/scenarios.md` | 확인 장면 8개 — C1 · C2 예시를 이어 읽는 순서 | | |
| `tools/check_semantics.py` | C2 뜻 검사 S1 ~ S8 (모양으로 못 잡는 규칙, 서버 의미 검사와 같은 규칙) | | |
| `tools/test_check_semantics.py` | 뜻 검사 S5·S8(목록 변경 · 되묻는 값 유지) 단위 시험 19개 | | |
| `tools/check_map.py` | C3 지도 모양 + 뜻 검사 M1 ~ M7(없는 화면 · STOP 화면에서 짚기 · 확인 없이 결제 짚기 · 모르는 빈칸 · 경로 끊김 등). 발행 전 운영도 같은 규칙 | | |
| `tools/check_common.py` | C1 · C2의 상태 · 이유 · 오류 코드 · 짚기 방식(`tapPolicy`) · 헤더 · 시간 상한이 C4와 같은지 | | |
| `CHANGELOG.md` | 판 번호 · 바뀐 것 · 승인 | | |

## 바꾸는 법
1. 계약 파일 고치기 → `CHANGELOG.md` 한 줄 → 예시도 맞게
2. PR → 해당 파트장 승인 → 머지. 그다음 코드
3. 깨지는 변경은 `/v2`

## 로컬에서 CI와 같은 검사 실행

Node.js 22.23.2와 Python 3.12.16을 준비하고 아래 명령을 저장소 루트에서 실행합니다.

```bash
python3 -m pip install 'PyYAML==6.0.3' 'jsonschema==4.26.0'
bash contracts/tools/check_contracts.sh
bash contracts/tools/replay_korail_smoke.sh
```

계약 검사는 C1·C2·C3 OpenAPI 문법, C1 60개, C2 46개, C2 의미 검사 22쌍·단위 시험 19개, C3 지도 6개, C4 공통값을 확인합니다. 모의 HTTP 검사는 기존 GET /guide와 코레일톡 POST /v1/guide/next의 정상·틀린 버튼 값을 확인합니다.

검토 기준으로 PR #9의 C2 0.2.2와 PR #10의 C1 0.7.0·C3·C4를 통합했습니다. 실제 Spring·AI 연계 시험에는 확인 뒤 짚기, WAIT 재조회·파드 전환, 동의 철회 동시성까지 포함합니다.

### Spring 연계 시 확인할 동작

- 확인 요청을 보낸 파드와 응답을 받는 파드를 바꿔 시험합니다. 결제 금액이 바뀌면 새 CONFIRM을 반환하고, 같은 확인 번호는 서버에서 한 번만 사용하도록 세션 상태를 갱신합니다.
- ALB 쿠키 고정을 끈 상태에서 WAIT 뒤 재요청을 다른 안내 파드로 보냅니다. 작업 소유권을 넘긴 뒤 예전 파드가 돌아와도 기존 응답이 새 결과를 덮지 않도록 소유권 또는 시도 번호를 응답 저장·갱신·해제 시 확인합니다. 새 AI 호출은 최초 15초 마감과 재호출 한도를 함께 적용합니다.
- 원문 저장 직전에 안내 DB 계정이 `account.consent_current` 뷰를 읽습니다. 같은 계정의 저장과 동의 철회는 DB에서 순서를 보장해야 합니다. 철회 완료와 동시에 늦게 저장을 시도해도 남은 원문이 없는지 별도 연계 시험으로 확인합니다.

호환성 검사는 `OASDIFF=/path/to/oasdiff bash contracts/tools/check_breaking.sh <비교 커밋>`으로 실행합니다. oasdiff 1.41.0을 사용하며, 호환성 변경은 경고로 표시하고 설치·파일 읽기 등 도구 실행 오류는 실패로 처리합니다.
