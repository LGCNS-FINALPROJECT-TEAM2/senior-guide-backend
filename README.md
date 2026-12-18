# senior-guide-backend
시니어 화면 안내 도우미 · 백엔드. 앱 요청과 현재 단계를 관리하고 화면 ID와 안내 결과를 앱에 반환합니다.

## Spring 서버 골격

Java 21, Spring Boot 3.5의 MVC와 가상 스레드를 사용합니다. Gradle 프로젝트는 `guide-service`, `account-service`, `ops-service`이며 서비스별 Dockerfile로 이미지를 따로 빌드합니다.

Java 21이 설치된 PC에서는 PR을 올리기 전에 저장소 루트에서 빌드를 확인합니다.

```sh
./gradlew build
```

Docker와 Compose가 있는 PC에서 저장소 루트의 예시 설정을 복사한 다음 세 서버를 띄웁니다.

```sh
cp -n .env.spring.example .env.spring
docker compose --env-file .env.spring -f compose.spring.yaml up --build --wait
```

| 서비스 | 호스트에서 확인할 주소 | 컨테이너 이미지 |
|---|---|---|
| 안내 | http://127.0.0.1:8080/actuator/health | `dotori-guide:local` |
| 계정 | http://127.0.0.1:8081/actuator/health | `dotori-account:local` |
| 운영 | http://127.0.0.1:8082/actuator/health | `dotori-ops:local` |

세 주소에서 HTTP 200과 `status: UP`을 확인합니다. 컨테이너 포트는 모두 8080입니다. 호스트 포트는 `.env.spring`에서 `GUIDE_HTTP_PORT`, `ACCOUNT_HTTP_PORT`, `OPS_HTTP_PORT`로 바꿀 수 있습니다. 기존 `docker compose up`으로 모의 CI 서버를 함께 실행한다면 `GUIDE_HTTP_PORT=18080`처럼 안내 서비스의 호스트 포트를 바꿉니다.

Compose는 PostgreSQL에 `guide`, `account`, `ops` 스키마와 각각의 DB 역할을 만들고, Spring 서비스마다 자기 역할로 연결합니다. 로컬 PostgreSQL과 모의 AI의 포트는 Compose 내부에서 사용합니다. 예시 비밀번호는 개인 PC에서만 사용합니다. 공유 개발 환경에서는 배포용 비밀값을 별도로 주입합니다. PostgreSQL 초기화는 새 볼륨을 처음 만들 때 실행되므로 기존 볼륨의 암호 변경은 DB 역할에서도 적용해야 합니다.

안내 서비스의 `AI_INTENT_BASE_URL`과 `AI_PICK_BASE_URL`은 로컬에서 기본으로 `http://ai-mock`을 가리킵니다. 이 컨테이너는 기존 `/guide.json` 고정 응답을 제공하고, 실제 C2를 호출하는 코드는 기능 구현에서 연결합니다. 안내 모듈에는 인수인계의 `SessionStore`, `RequestLedger`, `InFlightJobs`, `AiClient`, `MapCatalog`, `TapPolicy`, `UtteranceLog` 인터페이스 위치를 마련했습니다. API 동작과 DTO 생성은 확정된 계약을 기준으로 이어서 구현합니다.

중지할 때는 아래 명령을 사용합니다. 개발 데이터 볼륨은 유지됩니다.

```sh
docker compose --env-file .env.spring -f compose.spring.yaml down
```
