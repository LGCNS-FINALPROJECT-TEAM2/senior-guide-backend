# ADR-24 · 안내 서비스가 더한 라이브러리 5개: 출입증 확인 · 표 판 관리 · 입력 검사 · 시험용 DB · 가짜 AI

| 항목 | 값 |
|---|---|
| 상태 | 채택 요청 (PR #24와 같이 올림, 팀 규칙 RULE-LB) |
| 작성 | 김우석(플랫폼) · 2026-12-19 |
| 범위 | `guide-service/build.gradle`. 계정 서비스도 같은 부품을 쓰면 이 ADR을 따름 |
| 관련 | ADR-11(서비스 4개, 안내는 출입증 확인만) · ADR-21(Spring MVC + 가상 스레드) · ADR-02(실패 처리 8초 · 15초) · 계약 C1 0.11.0 · C2 0.6.0 |
| 버전 | Spring Boot 3.5.16 · Java 21. 버전 번호를 적지 않은 부품은 Spring Boot가 맞춘 버전을 씀 |

## 1. 사용자가 겪는 것 (왜)
- 어르신이 「다음에 뭐 눌러요?」 하고 물었을 때 서버가 **남의 출입증을 받아 주거나**, **세션을 잃거나**, **AI가 늦을 때 멈추면** 안내가 끊긴다
- 이 세 가지를 우리 손으로 다 짜면 시간이 오래 걸리고 보안 실수가 나기 쉽다. 그래서 Spring이 기본으로 맞춰 주는 부품을 먼저 쓰고, 시험은 실제와 같은 조건에서 돌린다

## 2. 기준값 (무엇이면 「됐다」)
| 기준 | 값 |
|---|---|
| 도장(서명)이 틀린 출입증 · 만료된 출입증 | 모두 401 `AUTH_EXPIRED` (시험 `GuideApiTest`) |
| 안내 서버가 출입증을 새로 찍을 수 있는가 | 없음. 공개키만 가짐 (ADR-11) |
| 세션 표 모양 | 어느 서버에서 켜도 같은 판(`V1__guide_session.sql`부터 판 번호로) |
| 계약 C1 입력 규칙을 어긴 요청 | 400 `BAD_REQUEST`, 코드에 손 검사 없이 |
| AI 8초 넘음 → WAIT, 15초 넘음 → 포기 응답, 일시 실패 1번 다시 | 시험으로 재현 (ADR-02) |
| 시험 실행 조건 | Docker 없이 Windows PC와 GitHub CI 둘 다에서 `./gradlew build` 통과 |

## 3. 결정

### 3-1. 출입증 확인: `spring-boot-starter-oauth2-resource-server`
- 고른 것: Spring Security의 리소스 서버. 공개키 하나로 RS256 서명만 확인한다 (`SecurityConfig`의 `NimbusJwtDecoder.withPublicKey(...).signatureAlgorithm(RS256)`)
- 고른 이유: 계정 서비스가 비밀키로 찍고 안내는 공개키로 확인만 하는 구조(ADR-11)와 그대로 맞는다. 만료 · 서명 확인을 검증된 코드가 한다
- 안 고른 것
  - 직접 JWT 검사 코드(jjwt 등): 알고리즘 바꿔치기(none · HS256) 막기 같은 보안 확인을 우리가 다 챙겨야 한다
  - HS256(비밀 하나를 두 서비스가 나눠 가짐): 쉽지만 안내도 출입증을 찍을 수 있게 되어 ADR-11과 어긋난다
  - 정문(게이트웨이)에서만 검사: 홈서버 · AWS 정문 구성이 아직 정해지지 않았고, 서비스 안에서 한 번 더 확인하는 편이 안전하다
- 실패하면: 공개키가 없거나 틀리면 서버가 켜지지 않는다. 계정 서비스가 생기기 전에는 개발용 열쇠(`./gradlew :guide-service:devToken`, 저장소 밖에 저장)로 같은 길을 쓴다

### 3-2. 표 판 관리: `flyway-core` · `flyway-database-postgresql`
- 고른 것: Flyway. `db/migration/V1__...sql`처럼 SQL 파일에 판 번호를 붙이고, 서버가 켜질 때 아직 안 넣은 판만 넣는다. 스키마는 `guide`
- 고른 이유: 세션 원본은 DB다(Redis 안 씀). 표 모양이 서버마다 다르면 안 된다. 바뀐 기록이 SQL 그대로 남아 리뷰하기 쉽다 (예: 다음 PR #31의 `V2`가 `end_type`을 32자로 늘림)
- 안 고른 것
  - JPA 자동 생성(`ddl-auto`): 켤 때마다 표를 마음대로 고쳐 데이터가 사라질 수 있다. 그래서 `ddl-auto: none`
  - Liquibase: 기능은 비슷하지만 XML · YAML로 적어 SQL보다 읽기 어렵다. 팀에 익숙한 사람도 없다
  - 손으로 SQL 돌리기: 어느 서버에 어느 판이 들어갔는지 남지 않는다
- 실패하면: 판이 안 맞으면 서버가 켜지지 않고 로그에 그 판 번호가 나온다. 이미 넣은 판 파일은 고치지 않고 새 판을 더한다

### 3-3. 입력 검사: `spring-boot-starter-validation`
- 고른 것: Bean Validation(표준). DTO 칸에 `@NotBlank` · `@Pattern` 같은 표시만 붙인다
- 고른 이유: 계약 C1의 입력 규칙을 한 곳(`GuideDtos`)에 모아 계약과 대조하기 쉽다. 어기면 공통 오류 처리기가 400으로 바꾼다
- 안 고른 것: 컨트롤러 안에서 손으로 if 검사: 규칙이 코드 곳곳에 흩어지고 빠뜨리기 쉽다
- 실패하면: 표시를 빠뜨리면 검사가 안 된다. 계약 예시(C1 코레일 ok · bad)로 시험해 잡는다

### 3-4. (시험만) 시험용 진짜 DB: `io.zonky.test:embedded-postgres` 2.1.0 + PostgreSQL 17.5.0 바이너리
- 고른 것: 시험이 시작될 때 진짜 PostgreSQL 17을 PC 안에서 잠깐 켠다. Docker가 필요 없다
- 고른 이유: 운영 DB와 같은 PostgreSQL로 시험해야 「시험은 통과, 실제에선 실패」가 없다. 팀원 PC(Windows)와 GitHub CI 모두에서 같은 명령으로 돈다
- 안 고른 것
  - Testcontainers: 사실상 표준이지만 Docker가 켜져 있어야 한다. 이 PC는 Docker가 자주 안 켜졌고 시험 하나 돌리는 데 더 무겁다
  - H2(메모리 DB): 빠르지만 PostgreSQL과 문법 · 잠금 동작이 달라 거짓 통과가 난다
- 실패하면: 운영 판(PostgreSQL 17)과 시험 판이 어긋나면 BOM 버전만 바꾼다. 나중에 Docker가 안정되면 Testcontainers로 옮겨도 시험 코드는 거의 그대로다

### 3-5. (시험만) 가짜 AI: `org.wiremock:wiremock-standalone` 3.13.1
- 고른 것: WireMock. 시험 안에서 가짜 AI 서버를 띄우고 「9초 늦게 답」 · 「한 번 503 뒤 성공」 같은 응답을 정해 둔다
- 고른 이유: ADR-02의 8초 WAIT · 15초 포기 · 일시 실패 1번 다시를 진짜 HTTP로 재현한다. AI 파트 서버 없이 C2 예시 그대로 시험할 수 있다
- 안 고른 것
  - OkHttp MockWebServer: 가볍지만 응답을 순서대로만 넣어 요청별 규칙(같은 `X-Job-Id` 다시 등)을 적기 불편하다
  - Spring `MockRestServiceServer`: 진짜 소켓을 열지 않아 시간 제한 · 연결 끊김을 재현하지 못한다
- 실패하면: 시험에서만 쓰므로 운영 서버에는 들어가지 않는다

## 4. 근거
- 팀 규칙 RULE-LB(개발 가이드 R-04): 라이브러리를 더하면 이유와 버린 대안을 ADR로 같은 PR에 올린다
- 시험: `./gradlew build` 통과, `GuideApiTest`(C1 코레일 예시 대조 · WAIT · 다시 하기 · 401 · 다른 계정 404)와 `MemoryInFlightJobsTest`
- 실행: Docker Compose로 띄워 코레일 한 바퀴(intent → next → end) 확인, 12/18 첫 통합에서 앱이 실제로 부름

## 5. 다시 볼 때
- 계정 서비스가 출입증을 찍기 시작하면 개발용 열쇠를 지우고 공개키만 바꾼다
- 서버가 여러 대가 되면 진행 중 AI 작업(메모리)을 어디에 둘지는 이 ADR이 아니라 따로 정한다
