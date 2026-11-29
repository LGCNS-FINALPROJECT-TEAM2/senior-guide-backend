"""
짧은 판단 캐시(11/27 밤 ② 판단 품질 세션, 기본 끔 GUIDE_QCACHE=off)
  「경험 재사용(GUIDE_EXP, 끔)」과 다름:
    경험 = 「비슷한 화면 + 같은 목표 칸」에서 전에 성공한 선택을 오래(파일) 다시 씀 → 숫자 · 시간만 다른 화면에 틀린 답이 굳었음(11/27)
    이 캐시 = 「AI에게 보낼 글이 한 글자도 같은 요청」만, 짧은 시간(기본 60초) · 이 프로세스 메모리에서만
  열쇠: 모델 · effort · 생각 · system 글 · user 글(목표 · 앱 지도 · [지금까지] · 화면 기억 · 화면 글자 · 버튼 목록 전부)의 해시
        → 화면 글자 하나, 지금까지 한 일 하나만 달라도 다른 열쇠
  넣는 조건: 하네스를 첫 번째 시도에 통과 · 행동이 TAP · SCROLL · WAIT · BACK · PICK_BY_USER · 확신도 ≥ 0.7
             (NEED_IMAGE · ASK · STOP · DONE · 하네스 다시 물은 답 · 말 지운 답은 안 넣음)
  꺼내기: 유효 시간 안 · 같은 열쇠 · 꺼낸 횟수 < GUIDE_QCACHE_MAX(기본 2) · 꺼낸 답도 하네스(check_plan)를 다시 통과
  지우기(무효화): 그 화면에서 「안 됨」(brain.reject) · 되돌아옴(observe undo) · 안내와 다른 칸을 누름 → 그 화면 지문의 항목 모두
"""
import hashlib, os, time

MODE = os.environ.get("GUIDE_QCACHE", "off")
TTL = float(os.environ.get("GUIDE_QCACHE_SEC", "60"))
MAX_HITS = int(os.environ.get("GUIDE_QCACHE_MAX", "2"))
PUT_ACTS = ("TAP", "SCROLL", "WAIT", "BACK", "PICK_BY_USER")
C = {}          # 열쇠 → dict(t, o, fp, hits)
STATS = dict(hit=0, miss=0, put=0, drop=0, expired=0)


def on():
    return MODE == "on"


def key(model, effort, think, system, user):
    h = hashlib.sha1()
    for x in (model, effort, str(think), system, user):
        h.update(str(x).encode("utf-8")); h.update(b"\x00")
    return h.hexdigest()


def get(k, now=None):
    now = time.time() if now is None else now
    e = C.get(k)
    if not e:
        STATS["miss"] += 1
        return None
    if now - e["t"] > TTL or e["hits"] >= MAX_HITS:
        C.pop(k, None)
        STATS["expired"] += 1; STATS["miss"] += 1
        return None
    e["hits"] += 1
    STATS["hit"] += 1
    return dict(e["o"])


def put(k, o, fp, first_try=True, now=None):
    if not first_try or not isinstance(o, dict) or o.get("action") not in PUT_ACTS:
        return False
    try:
        if float(o.get("confidence") or 0) < 0.7:
            return False
    except (TypeError, ValueError):
        return False
    C[k] = dict(t=time.time() if now is None else now, o={x: v for x, v in o.items() if not x.startswith("_")}, fp=fp, hits=0)
    STATS["put"] += 1
    return True


def drop_fp(fp):
    ks = [k for k, e in C.items() if e["fp"] == fp]
    for k in ks:
        C.pop(k, None)
    STATS["drop"] += len(ks)
    return len(ks)


def clear():
    C.clear()
