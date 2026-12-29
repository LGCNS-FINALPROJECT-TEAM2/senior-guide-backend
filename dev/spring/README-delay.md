# 배민 지연 시험 (WBS 5.1.2.2)

버튼 판단 AI가 늦을 때 안내 서버의 답 순서와 시간을 재고 파일로 남깁니다.
진짜 AI와 폰은 쓰지 않습니다. 화면은 계약 예시(`contracts/examples/baemin`)입니다.

## 통과 기준

| AI가 늦는 시간 | 답의 순서 | 시간 |
|---|---|---|
| 2초 | `GUIDE` | 2초 |
| 10초 | `WAIT` → `GUIDE` | `WAIT` 8초, `GUIDE` 11초쯤(3초 뒤 다시 물음) |
| 20초 | `WAIT` → `PICK_BY_USER` | `WAIT` 8초, `PICK_BY_USER` 15초 |

- 시간은 정한 때보다 0.2초 빠르거나 1초 늦은 데까지 통과입니다. 더 빠르면 AI가 늦지 않은 것이라 실패입니다.
- 다시 물어도 AI는 한 번만 부릅니다.
- 테두리 대상(`target`)은 `GUIDE`에만 있고, 번호는 가짜 AI가 고른 4번입니다.
- `PICK_BY_USER`의 이유는 `AI_RETRY_EXHAUSTED`입니다.
- 각 요청은 폰 제한 10초 안에 끝납니다.

## 실행

저장소 맨 위 폴더에서 실행합니다. `.env.spring`은 README의 「Spring 서버 골격」대로 준비합니다.
이름(`dotori-delay`)과 포트를 따로 써서 이미 돌고 있는 서버와 DB는 건드리지 않습니다.

```sh
export SPRING_IMAGE_TAG=delay GUIDE_HTTP_PORT=18080 ACCOUNT_HTTP_PORT=18081 OPS_HTTP_PORT=18082
DC="docker compose -p dotori-delay --env-file .env.spring -f compose.spring.yaml -f dev/spring/compose.delay.yaml"
$DC up --build --wait
$DC exec -T postgres sh /opt/dotori/seed-dev-consent.sh
python3 -B dev/spring/check_ai_delay.py --token-file ~/.dotori-dev/dev-token.txt --version $(git rev-parse --short HEAD)
```

한 번에 30초쯤 걸립니다. `--rounds 3`을 붙이면 세 번 되풀이합니다. 1보다 작은 값은 실행 전에 거절합니다(끝 코드 2).
토큰은 `DEV_ACCOUNT_ID` 계정의 것이어야 하고, 파일 내용은 화면과 기록에 남지 않습니다.

끝나면 시험용 컨테이너와 시험용 DB를 지웁니다.

```sh
$DC down -v
```

## 기록 위치

`build/ai-delay/ai-delay-<날짜>-<시각>.json`. 저장소에는 올라가지 않습니다.
요청마다 물은 시각, 답한 시각, 걸린 시간, 상태, 이유, 테두리 유무와 번호, AI를 부른 횟수가 남습니다.
화면 글자, 토큰, 세션 번호는 남기지 않습니다.

서버 쪽은 안내 서버 로그의 `pick give up … code=JOB_DEADLINE`으로 대조합니다. `c2_call_log`에는 같은 호출이 `CONNECTION`과 `server_wait_ms` 15000쯤으로 남습니다.

끝 코드는 0 = 모두 통과, 1 = 실패 있음, 2 = 시험을 못 함입니다.

도구 자체의 시험: `python3 -B dev/spring/test_check_ai_delay.py`
