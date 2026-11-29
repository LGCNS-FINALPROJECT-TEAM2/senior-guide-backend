"""
밤 작업용 AI 판단 시험 (비용 기록 · $5 상한).
python -I ai.py text  <txt파일> "<목표>"            글자 목록 + Haiku
python -I ai.py image <png파일> "<목표>" [sonnet|haiku]  스크린숏 + 모델
키는 Windows 사용자 환경 변수에서 읽음(출력 · 저장 안 함).
"""
import base64, datetime, io, json, os, subprocess, sys, time
sys.stdout.reconfigure(encoding="utf-8")
from PIL import Image

BASE = os.path.dirname(os.path.abspath(__file__))
COST = os.path.join(BASE, "api_cost.jsonl")
LIMIT = 5.0
HAIKU, SONNET = "claude-haiku-5-5", "claude-sonnet-5-5"
PRICE = {HAIKU: (0.10, 0.50), SONNET: (2.00, 10.00)}  # $/100만 토큰 (live_guide.py와 같음)

SYS = ("너는 어르신 스마트폰 길잡이의 판단기야. 화면 정보와 목표를 보고 '다음에 누를 곳 하나'를 고른다. "
       "결제·주문·예매·전송·동의·로그인 버튼이면 stop=true. 사람이 직접 골라야 하면(사진, 좌석 등) pick_by_user=true. "
       "반드시 JSON 하나만: {\"screen\":\"화면 종류 한 줄\",\"target\":\"누를 것의 글자 또는 설명\","
       "\"bounds\":[l,t,r,b] 또는 null,\"say\":\"어르신께 할 말(쉬운 말 1문장)\",\"stop\":false,"
       "\"pick_by_user\":false,\"unsure\":false,\"read\":\"화면에서 읽은 핵심 정보(목록이면 3줄까지)\"}")


def key():
    k = os.environ.get("ANTHROPIC_API_KEY") or subprocess.run(
        ["powershell.exe", "-NoProfile", "-Command",
         "[Environment]::GetEnvironmentVariable('ANTHROPIC_API_KEY','User')"],
        capture_output=True, text=True).stdout.strip()
    return k


def spent():
    if not os.path.exists(COST):
        return 0.0
    return sum(json.loads(l)["usd"] for l in open(COST, encoding="utf-8") if l.strip())


CACHE = os.environ.get("GUIDE_CACHE", "on") == "on"  # 11/27 오후 우석님: 기본 켬(끄려면 off)
NO_SCHEMA = set()  # JSON 스키마 강제를 거절한 모델(그땐 프롬프트 + 하네스 검사만으로)


def call(model, content, tag, system=None, schema=None, quiet=False, effort="low", think=True, max_tokens=1024):
    """system: 안 주면 SYS(옛 코드 호환). schema: 주면 답을 그 JSON 스키마로 강제(structured outputs, 11/25 brain.py)
    think=False: Haiku 5.5 생각 끄기(effort high 이하에서만 됨, 11/25 밤 속도). max_tokens: 생각까지 포함한 상한(11/25 밤: 1024에서 잘려 다시 부른 일 있음)"""
    import anthropic  # 폰 · AI 없이 도는 시험에서는 안 깔려 있어도 되게
    if spent() >= LIMIT:
        print(f"상한 ${LIMIT} 도달 — 호출 안 함"); sys.exit(2)
    c = anthropic.Anthropic(api_key=key())
    t = time.time()
    oc = {"effort": effort}
    if schema and model not in NO_SCHEMA:
        oc["format"] = {"type": "json_schema", "schema": schema}
    sysv = system or SYS
    if CACHE:  # 11/27 오후(기본 끔): system(규칙 + 스키마)을 캐시 → 돈 약 −30%, 판단 같음(lab/screen-ai 47/48). 5분 안에 다시 부르면 읽기 값
        sysv = [{"type": "text", "text": sysv, "cache_control": {"type": "ephemeral"}}]
    kw = dict(model=model, max_tokens=max_tokens, system=sysv, messages=[{"role": "user", "content": content}],
              output_config=oc)
    if model == SONNET:
        kw["thinking"] = {"type": "between_tools"}  # 생각 끄기 (live_guide.py와 같음)
    elif not think and effort in ("low", "medium", "high"):
        kw["thinking"] = {"type": "disabled"}
    try:
        r = c.messages.create(**kw)
    except anthropic.BadRequestError as e:
        if "format" not in oc:
            raise
        print(f"[{model}] JSON 스키마 강제 거절 → 프롬프트만으로: {str(e)[:120]}")
        NO_SCHEMA.add(model); oc.pop("format")
        r = c.messages.create(**kw)
    dt = time.time() - t
    i, o = PRICE[model]
    cw = getattr(r.usage, "cache_creation_input_tokens", 0) or 0
    cr = getattr(r.usage, "cache_read_input_tokens", 0) or 0
    usd = (r.usage.input_tokens * i + cw * i * 1.25 + cr * i * 0.1 + r.usage.output_tokens * o) / 1e6  # 캐시 쓰기 1.25배 · 읽기 0.1배
    with open(COST, "a", encoding="utf-8") as f:
        f.write(json.dumps(dict(time=datetime.datetime.now().strftime("%H:%M:%S"), tag=tag, model=model,
                                inp=r.usage.input_tokens, out=r.usage.output_tokens, sec=round(dt, 1), cw=cw, cr=cr,
                                usd=round(usd, 5)), ensure_ascii=False) + "\n")
    txt = "".join(b.text for b in r.content if b.type == "text")
    print(f"[{model} · {dt:.1f}s · in {r.usage.input_tokens} out {r.usage.output_tokens} · ${usd:.4f} · 누적 ${spent():.3f}]")
    if not quiet:
        print(txt)
    return txt


def main():
    mode, path, goal = sys.argv[1], sys.argv[2], sys.argv[3]
    tag = os.path.basename(path)
    if mode == "text":
        body = open(path, encoding="utf-8").read()
        call(HAIKU, f"목표: {goal}\n\n화면 글자 목록(C=누를 수 있음, [l,t,r,b]):\n{body[:12000]}", tag)
    else:
        model = SONNET if (len(sys.argv) < 5 or sys.argv[4] == "sonnet") else HAIKU
        im = Image.open(path).convert("RGB")
        w, h = im.size
        im = im.resize((540, int(h * 540 / w)))
        buf = io.BytesIO(); im.save(buf, "JPEG", quality=80)
        b64 = base64.b64encode(buf.getvalue()).decode()
        call(model, [{"type": "image", "source": {"type": "base64", "media_type": "image/jpeg", "data": b64}},
                     {"type": "text", "text": f"목표: {goal}\n화면은 원래 {w}x{h}인데 540 폭으로 줄였어. bounds는 원래 크기 좌표로."}],
             tag + ":" + model)


if __name__ == "__main__":
    main()
