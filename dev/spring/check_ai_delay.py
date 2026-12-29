"""배민 화면에서 AI가 늦을 때 안내 서버의 답 순서와 시간을 재고 기록한다(5.1.2.2).

실행 방법과 통과 기준: dev/spring/README-delay.md
화면은 저장소의 계약 예시(contracts/examples/baemin)를 쓴다. 기록에는 화면 글자, 토큰, 세션 번호를 남기지 않는다.
끝 코드 0 = 모두 통과, 1 = 실패 있음, 2 = 시험을 못 함.
"""

import argparse
import json
import sys
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCREEN = ROOT / "contracts/examples/baemin/ok01-next-ask-sauce.request.json"
PICK = 4                # 가짜 AI가 고르는 번호. 예시 화면의 소스 「랜치」 칸. 누를 수 있고 돈 버튼이 아님
WAIT_AT = 8.0           # 서버가 「잠시만요」를 주는 때
GIVE_UP_AT = 15.0       # 서버가 AI를 포기하는 때
SLACK = 1.0             # 이만큼까지 늦어도 통과
EARLY = 0.2             # 시계 차이로 이만큼까지 빨라도 통과
ASK_AGAIN = 3.0         # WAIT 뒤 다시 묻기까지의 시간
PHONE_TIMEOUT = 10.0    # 폰이 한 요청을 기다리는 시간

# AI가 늦는 시간 → 나와야 하는 답의 순서
CASES = {2: ["GUIDE"], 10: ["WAIT", "GUIDE"], 20: ["WAIT", "PICK_BY_USER"]}


def between(value, start):
    return start - EARLY <= value <= start + SLACK


def judge(delay, steps, ai_calls):
    """기대와 다른 점을 글로 돌려준다. 비어 있으면 통과."""
    bad = []
    got = [s["status"] for s in steps]
    if got != CASES[delay]:
        return [f"답 순서가 {CASES[delay]}여야 하는데 {got}"]
    if ai_calls != 1:
        bad.append(f"AI를 한 번만 불러야 하는데 {ai_calls}번")
    for s in steps:
        if s["tookSec"] >= PHONE_TIMEOUT:
            bad.append(f"{s['order']}번째 요청이 폰 제한 {PHONE_TIMEOUT:g}초를 넘김")
        want = PICK if s["status"] == "GUIDE" else None
        if s["hasTarget"] != (want is not None) or s["targetIdx"] != want:
            bad.append(f"{s['order']}번째 답의 테두리 번호가 {want}이어야 하는데 {s['targetIdx']}")
    if got[0] == "WAIT":
        if not between(steps[0]["answeredAtSec"], WAIT_AT):
            bad.append(f"「잠시만요」가 {steps[0]['answeredAtSec']}초에 옴")
        if steps[0]["reason"] != "AI_TIMEOUT" or steps[0]["retryAfterMs"] != 3000:
            bad.append("「잠시만요」의 이유나 다시 물을 시간이 다름")
    last = steps[-1]
    if last["status"] == "PICK_BY_USER":
        if not between(last["answeredAtSec"], GIVE_UP_AT):
            bad.append(f"직접 고르기가 {last['answeredAtSec']}초에 옴")
        if last["reason"] != "AI_RETRY_EXHAUSTED":
            bad.append(f"직접 고르기 이유가 {last['reason']}")
    else:
        # AI 답이 온 때와 다시 물은 때 가운데 늦은 쪽. 그보다 빠르면 AI가 늦지 않은 것이라 시험이 아님
        guide_at = max(delay, WAIT_AT + ASK_AGAIN if len(got) > 1 else 0)
        if not between(last["answeredAtSec"], guide_at):
            bad.append(f"안내가 {guide_at:g}초쯤이어야 하는데 {last['answeredAtSec']}초에 옴")
    return bad


def http(url, body=None, token=None, timeout=30):
    headers = {"Content-Type": "application/json", "X-App-Version": "0.1.0"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if body is None else json.dumps(body).encode("utf-8")
    with urllib.request.urlopen(urllib.request.Request(url, data, headers), timeout=timeout) as res:
        return json.load(res)


def run_case(guide, slow_ai, token, delay):
    http(slow_ai + "/control", {"delay": delay, "pick": PICK})
    req = json.loads(SCREEN.read_text(encoding="utf-8"))
    # 없는 세션 번호와 목표를 같이 보내면 서버가 새 세션을 만들어 번호를 준다(C1 0.9.0)
    req.update(sessionId="gs_" + uuid.uuid4().hex, snapshotId="snap_" + uuid.uuid4().hex[:12], stuck="NONE",
               goal={"package": req["app"]["package"], "version": None, "task": "order_food",
                     "slots": {"menu": "에그마요"}})
    steps = []
    begin = time.monotonic()
    while len(steps) < 6:
        req["requestId"] = str(uuid.uuid4())
        asked = time.monotonic()
        res = http(guide + "/v1/guide/next", req, token)
        answered = time.monotonic()
        target = res.get("target")
        steps.append({"order": len(steps) + 1, "stuck": req["stuck"], "askedAtSec": round(asked - begin, 2),
                      "answeredAtSec": round(answered - begin, 2), "tookSec": round(answered - asked, 2),
                      "status": res["status"], "reason": res.get("reason"),
                      "retryAfterMs": res.get("retryAfterMs"), "hasTarget": target is not None,
                      "targetIdx": (target or {}).get("idx")})
        req["sessionId"] = res.get("sessionId") or req["sessionId"]
        if res["status"] != "WAIT":
            break
        time.sleep((res.get("retryAfterMs") or 3000) / 1000)
        req["stuck"] = "WAITING"
    calls = http(slow_ai + "/control")["calls"]
    http(guide + "/v1/guide/end", {"sessionId": req["sessionId"], "requestId": str(uuid.uuid4()),
                                   "endType": "USER_STOP"}, token)
    problems = judge(delay, steps, calls)
    return {"aiDelaySec": delay, "aiCalls": calls, "steps": steps, "pass": not problems, "problems": problems}


def rounds(text):
    n = int(text)
    if n < 1:
        raise argparse.ArgumentTypeError("1 이상이어야 함")
    return n


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser(description="배민 지연 시험")
    p.add_argument("--token-file", required=True, type=Path, help="시험 계정 토큰 파일. 내용은 찍지 않음")
    p.add_argument("--guide", default="http://127.0.0.1:18080")
    p.add_argument("--slow-ai", default="http://127.0.0.1:18099")
    p.add_argument("--rounds", type=rounds, default=1, help="되풀이 횟수(1 이상). 한 번에 약 30초")
    p.add_argument("--version", default="unknown", help="시험한 안내 서버의 커밋")
    p.add_argument("--out", type=Path, default=ROOT / "build/ai-delay")
    a = p.parse_args()
    started = datetime.now().astimezone()
    results = []
    try:
        token = a.token_file.read_text(encoding="utf-8").strip()
        for n in range(1, a.rounds + 1):
            for delay in CASES:
                r = {"round": n, **run_case(a.guide, a.slow_ai, token, delay)}
                results.append(r)
                flow = " → ".join(f"{s['answeredAtSec']}초 {s['status']}" for s in r["steps"])
                print(f"[{'통과' if r['pass'] else '실패'}] {n}회 AI {delay}초 지연: {flow} (AI {r['aiCalls']}번)")
                for x in r["problems"]:
                    print("   - " + x)
    except urllib.error.HTTPError as e:
        print(f"시험을 못 함: {e.url} 이 HTTP {e.code}. 401이면 토큰, 503이면 AI 동의 표를 확인", file=sys.stderr)
        return 2
    except (OSError, KeyError, ValueError) as e:
        print(f"시험을 못 함: {type(e).__name__}. 서버 주소와 토큰 파일을 확인", file=sys.stderr)
        return 2
    a.out.mkdir(parents=True, exist_ok=True)
    path = a.out / f"ai-delay-{started:%Y%m%d-%H%M%S}.json"
    path.write_text(json.dumps({"wbs": "5.1.2.2", "startedAt": started.isoformat(timespec="seconds"),
                                "guideVersion": a.version, "ai": "slow_ai.py(가짜)", "results": results},
                               ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    ok = sum(r["pass"] for r in results)
    print(f"{ok}/{len(results)} 통과. 기록: {path}")
    return 0 if ok == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
