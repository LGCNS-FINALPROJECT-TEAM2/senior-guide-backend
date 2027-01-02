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

안내 서비스의 `AI_INTENT_BASE_URL`과 `AI_PICK_BASE_URL`은 로컬에서 기본으로 `http://ai-mock`을 가리킵니다. 이 컨테이너는 기존 `/guide.json`과 함께 계약 C2 코레일 예시(`/ai/v1/intent` = 시작 전 확인, `/ai/v1/pick` = 「출발」 짚기)를 POST에 돌려줍니다. 진짜 AI 서버로 바꿀 때는 두 값을 그 주소로 바꿉니다.

### 안내 API (WBS 5.1.1, 계약 C1 0.11.0)

`POST /v1/guide/intent` · `/v1/guide/next` · `/v1/guide/end`를 받습니다. 출입증(RS256 JWT)이 없거나 틀리면 401 `AUTH_EXPIRED`입니다. 계정 서비스가 생기기 전에는 개발용 열쇠로 찍은 토큰을 씁니다.

```sh
./gradlew :guide-service:devToken
```

열쇠와 토큰은 저장소 밖 `~/.dotori-dev`에 만들어집니다. 찍혀 나온 `GUIDE_JWT_PUBLIC_KEY=` 줄을 `.env.spring`에 넣습니다. 비밀키와 토큰은 저장소와 공개 채널에 올리지 않습니다. 새 DB 볼륨에서는 세 서버가 뜬 뒤 시험 계정(`DEV_ACCOUNT_ID`, 기본 `acc_dev_1`)의 외부 AI 동의를 한 번 넣습니다(아래 「동의 API」). 동의가 꺼져 있으면 AI를 부르지 않고 STOP(NO_AI_CONSENT)으로 멈추고, 동의를 읽지 못하면 503 SERVER_BUSY로 답합니다(C1 0.17.1).

AI 답을 8초 안에 못 받으면 `WAIT`(`AI_TIMEOUT`, 3초 뒤 다시)를 주고, 서버는 같은 작업을 15초까지 계속합니다. 앱이 `stuck: WAITING`으로 다시 물으면 새로 부르지 않고 그 작업의 결과를 줍니다. 15초를 넘기면 포기 응답(`AI_RETRY_EXHAUSTED`)입니다. 앱이 목록을 넘겼는데 그대로라고 `stuck: NO_MOVE`를 보내면 AI를 부르지 않고 직접 고르기(`PICK_BY_USER`)로 답합니다. 일시적 실패는 같은 작업 번호로 1번만 다시 합니다. 진행 중 작업은 파드 메모리에 있어 서버가 여러 대이면 다시 묻기가 다른 서버로 갈 수 있습니다(확인 필요). 세션 원본은 `guide.guide_session` 표(Flyway `V1`)입니다. 커넥톰, 민감 화면 기다림, 확인 뒤 짚기, 화면 이미지, 요청 한도는 아직 없습니다.

계정 서비스에는 휴대폰 인증번호 API(계약 C1 `/v1/auth/phone/code` · `/v1/auth/phone/verify`)가 있습니다. 문자는 기본이 모의(`ACCOUNT_SMS_PROVIDER=mock`)라 실제로 오지 않습니다. `ACCOUNT_SMS_PROVIDER=solapi`로 켜면 솔라피로 진짜 문자가 나가고 요금이 붙습니다. 이때 `ACCOUNT_SOLAPI_API_KEY` · `ACCOUNT_SOLAPI_API_SECRET` · `ACCOUNT_SOLAPI_FROM`(솔라피에 등록한 발신 번호, 숫자만)이 하나라도 비거나 고정 인증번호가 같이 켜져 있으면 계정 서비스가 시작하지 않습니다. 앱이 문자를 읽어 저절로 채우려면 `ACCOUNT_SMS_APP_HASH`에 앱 해시 11자를 넣습니다. 앱에서 시험할 때는 `.env.spring`에 `ACCOUNT_PROFILES=dev`와 `ACCOUNT_DEV_FIXED_CODE=000000`을 넣으면 인증번호가 늘 그 값입니다. dev · local · test 프로필이 아닌데 고정 번호가 설정되어 있으면 계정 서비스가 시작하지 않습니다. `ACCOUNT_PHONE_HMAC_KEY`(32자 이상)는 휴대폰 번호를 해시하는 열쇠이며, 바꾸면 저장된 번호를 다시 찾을 수 없습니다.

휴대폰 가입 · 로그인(`/v1/auth/phone/signup` · `/login`)은 출입증(RS256 JWT, `sub` = 계정 번호 · 15분)과 새로 받기 표(30일, DB에는 HMAC만)를 줍니다. 서명 비밀키 `ACCOUNT_JWT_PRIVATE_KEY`(PKCS#8 PEM 또는 머리줄 없는 base64)가 비면 어느 프로필에서도 계정 서비스가 시작하지 않습니다. 개발에서는 `./gradlew :guide-service:devToken`이 만든 열쇠 쌍을 같이 쓰면 계정 서비스가 준 출입증을 안내 서비스가 그대로 받습니다: `.env.spring`에 `ACCOUNT_JWT_PRIVATE_KEY=` 뒤로 `~/.dotori-dev/dev-jwt-private.b64` 내용을 한 줄로 넣습니다(`GUIDE_JWT_PUBLIC_KEY`는 같은 쌍의 공개키). 비밀키는 저장소와 공개 채널에 올리지 않습니다.

새로 받기 표는 `/v1/auth/refresh`를 부를 때마다 바뀝니다. 같은 표가 10초 안에 다시 오면 방금 준 답을 그대로 주고, 그 뒤에 오면 그 계정의 표를 모두 끊습니다. `/v1/auth/logout`은 그 폰만 끊습니다. 10초 동안 둘 답은 옛 표에서 만든 열쇠로 암호화해 DB에 두므로 새 환경 변수는 없습니다.

탈퇴(`DELETE /v1/account`)는 로그인 수단, 새로 받기 표, 남은 인증번호와 번호 확인 표를 바로 지우고 동의를 모두 끕니다. 번호별 발송 횟수는 하루 한도를 지키려고 남깁니다. 계정 줄은 `DELETED`와 탈퇴 시각만 남습니다. 계정 · 동의 이력 · 안내 기록을 마저 지우는 일은 아직 없습니다(WBS 5.9.1.5에서 방법을 정함). 간편 로그인 회사의 연결 끊기는 간편 로그인(WBS 5.2.3.2)과 같이 넣습니다.

매일 03:00(한국)에 두 서버가 각자 자기 기록을 정리합니다. 03:00에 꺼져 있었으면 다음 날 지웁니다.

- 계정 서비스: 기간이 지난 인증번호, 번호 확인 표, 새로 받기 표. 번호별 발송 횟수는 마지막 발송 뒤 2일이 지나고 막힘도 풀렸을 때. 끄기 `ACCOUNT_CLEANUP_CRON=-`
- 안내 서비스: 마지막 요청 뒤 30분이 지난 안내는 바로 이어지지 않고(404, `next`에 `goal`이 있으면 새 세션), 03:00에 `EXPIRED`로 끝내며 목표를 비웁니다. 그 밖에 끝난 안내의 목표는 끝날 때 비우고, 기록은 30일 뒤 지웁니다. 끄기 `GUIDE_CLEANUP_CRON=-`

```sh
curl -s -X POST http://127.0.0.1:8081/v1/auth/phone/code -H "Content-Type: application/json" -d '{"phoneNumber":"01000000000","appVersion":"0.1.0"}'
curl -s -X POST http://127.0.0.1:8081/v1/auth/phone/verify -H "Content-Type: application/json" -d '{"verifyId":"<위 응답의 verifyId>","code":"000000"}'
```

버튼 판단 AI가 늦을 때의 답 순서와 시간은 [배민 지연 시험](dev/spring/README-delay.md)으로 확인합니다.

### 동의 API (WBS 5.2.2.4, 계약 C1 `/v1/account/consents`)

계정 서비스가 `GET`으로 지금 동의 상태를 주고, `PUT`으로 바뀐 항목을 받습니다. 둘 다 출입증이 필요하고 계정 번호는 출입증의 `sub`만 씁니다. 켬 · 끔이나 문구 판이 바뀔 때마다 `account.consent_event`에 한 줄이 쌓이고, 같은 요청을 다시 보내면 늘지 않습니다. 안내 서비스는 AI를 부르기 전마다 뷰 `account.consent_current`를 읽으므로 저장된 값은 다음 안내 요청부터 쓰입니다. 한 번도 고르지 않은 항목은 뷰에 줄이 없습니다(경로 공유 `ROUTE_SHARE`는 줄이 없으면 켬).

새 DB 볼륨에서는 세 서버가 뜬 뒤 시험 계정과 외부 AI 동의를 한 번 넣습니다. 다시 실행해도 이미 고른 동의는 바꾸지 않습니다.

```sh
docker compose --env-file .env.spring -f compose.spring.yaml exec -T postgres sh /opt/dotori/seed-dev-consent.sh
```

#### 가족 시험 계정 (WBS 5.2.2.2)

가족마다 계정(`acc_family_01`부터)과 짧은 토큰을 하나씩 씁니다. 토큰은 `devToken`이 만든 열쇠로 서명하므로 서버 설정과 기존 `acc_dev_1` 토큰은 그대로입니다. 유효 기간은 최대 7일이고, 결과는 `~/.dotori-dev/family`에 계정마다 파일 하나로 저장됩니다.

```sh
./gradlew :guide-service:familyTokens -PfamilyCount=5 -PfamilyUntil=2026-12-31T23:59:00+09:00
```

계정 서비스가 한 번 떠서 동의 표가 생긴 뒤, DB에 계정을 만듭니다. 외부 AI 전송에 실제로 동의한 가족의 번호만 동의를 넣습니다. 동의가 없는 계정은 AI를 부르지 않고 STOP(NO_AI_CONSENT)으로 멈춥니다. 시험이 끝나면 `close`로 모든 가족 계정의 동의를 끕니다. 마지막에 계정별 동의 상태가 표로 나옵니다.

```sh
docker compose --env-file .env.spring -f compose.spring.yaml exec -T postgres sh -s -- accounts 5 < dev/spring/seed-family.sh
docker compose --env-file .env.spring -f compose.spring.yaml exec -T postgres sh -s -- consent 1 2 5 < dev/spring/seed-family.sh
docker compose --env-file .env.spring -f compose.spring.yaml exec -T postgres sh -s -- close < dev/spring/seed-family.sh
```

이 API가 생기기 전에 만든 개발 DB에는 시험용 동의 표가 먼저 있어, 계정 서비스가 `non-empty schema` 오류로 시작하지 않을 수 있습니다. 그때만 DB를 백업하고 `ACCOUNT_BASELINE_ONCE=true`로 한 번 켭니다. 시험용 동의는 새 표로 옮겨지고 옛 표는 지워집니다. 한 번 켜진 뒤에는 이 값을 뺍니다. 안내 서비스의 DB 역할 `dotori_guide`가 없으면 이행이 멈춥니다.

중지할 때는 아래 명령을 사용합니다. 개발 데이터 볼륨은 유지됩니다.

```sh
docker compose --env-file .env.spring -f compose.spring.yaml down
```
