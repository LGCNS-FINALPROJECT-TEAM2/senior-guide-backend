"""
화면 구조화(11/27 밤 ② 판단 품질 세션, 11/28부터 기본 pos · 끄려면 GUIDE_GROUP=off)
  문제: 인원 시트 「어른 · 5 · 어린이 · 0 …」이 평평한 글자 목록으로 가서 숫자 「5」가 어느 줄 것인지 AI가 모름
        (info_lines가 위치를 빼고 같은 「0」을 하나로 합침)
  풀이: 누를 수 없는 글자를 가까운 버튼과 「줄 · 묶음」으로 묶어 프롬프트에 한 단락 더 넣음
  모드
    pos    : 같은 높이(세로로 겹침) 글자 · 버튼을 한 줄로, 왼 → 오른. 앱 공통, 좌표만 씀(dump_fast에도 있음)
    parent : 같은 바깥 칸(글자를 감싼 가장 작은 칸) 안의 글자 · 버튼을 한 묶음. 바깥 칸이 있는 화면(uiautomator)에서만 걸림
             ※ 폰 입력(dump_fast)은 글자 있는 칸만 평평하게 줘서 부모 노드가 거의 없음 → 코레일 기록 대부분 안 걸림
    both   : parent 묶음 먼저, 남은 글자는 pos 줄로
  바꾸는 것은 AI에게 보여 주는 글만(후보 번호 · 지문 · 하네스 · 울타리는 그대로)
"""
import phone
from mask import mask_text

ROW_MAX_H = 250    # 이보다 큰 칸(카드 · 배너)은 줄 만들기에서 뺌(줄을 삼킴)
MAX_ROWS = 25
MAX_GROUPS = 12


def _h(b):
    return b[3] - b[1]


def _area(b):
    return max(0, b[2] - b[0]) * max(0, b[3] - b[1])


def _info_nodes(ns, cands):
    """누를 수 없는 글자 칸(버튼 안 글자는 뺌) — brain.info_lines와 같은 기준이지만 같은 글자도 칸마다 따로"""
    out = []
    for n in ns:
        L = phone.label(n)
        if not L or n["click"] or any(phone.inside(c["b"], n["b"]) for c in cands):
            continue
        out.append(n)
    return out


def _item_text(it):
    if it[0] == "c":
        c = it[1]
        return f"{c['id']}({mask_text(c['text'])[:14]})"
    return "'" + mask_text(phone.label(it[1]))[:24] + "'"


def _join(rows, it):
    """it를 가장 많이 겹치는 줄에 넣음(겹침 ≥ 그 칸 높이의 50%). 없으면 새 줄"""
    b = it[2]
    best, bov = None, 0
    for r in rows:
        top, bot = r["span"]
        ov = (min(bot, b[3]) - max(top, b[1])) / max(1, min(_h(b), bot - top))
        if ov >= 0.5 and ov > bov:
            best, bov = r, ov
    if best:
        best["items"].append(it)
        best["span"] = (min(best["span"][0], b[1]), max(best["span"][1], b[3]))
    else:
        rows.append(dict(items=[it], span=(b[1], b[3])))


def _rows(items):
    """items: [(kind, obj, box)] → 줄. 버튼(키가 큰 칸)으로 먼저 줄을 세우고, 글자를 가장 많이 겹치는 줄에 붙임
    (11/27 밤: 첫 번째로 겹치는 줄에 넣으니 인원 숫자 「5」가 「어른」 글자 줄과 못 겹쳐 따로 떨어짐)"""
    rows = []
    key = lambda x: (x[2][1] + x[2][3]) / 2
    for it in sorted([x for x in items if x[0] == "c"], key=key):
        _join(rows, it)
    for it in sorted([x for x in items if x[0] == "i"], key=key):
        _join(rows, it)
    return sorted(rows, key=lambda r: r["span"][0])


def _pos(ns, cands, infos):
    items = [("i", n, n["b"]) for n in infos if 0 < _h(n["b"]) <= ROW_MAX_H] + \
            [("c", c, c["b"]) for c in cands if 0 < _h(c["b"]) <= ROW_MAX_H]
    lines, used = [], set()
    for r in _rows(items):
        its = r["items"]
        if len(its) < 2 or not any(k == "i" for k, _, _ in its):
            continue  # 글자 없는 줄(버튼만)은 버튼 목록에 이미 있음
        its.sort(key=lambda x: x[2][0])
        lines.append("줄: " + " ".join(_item_text(x) for x in its))
        used.update(id(o) for k, o, _ in its if k == "i")
        if len(lines) >= MAX_ROWS:
            break
    return lines, used


def _parent(ns, cands, infos):
    W = max((n["b"][2] for n in ns), default=1080)
    H = max((n["b"][3] for n in ns), default=2400)
    groups = {}
    for n in infos:
        enc = [m for m in ns if m is not n and m["b"] != n["b"] and phone.inside(m["b"], n["b"]) and _area(m["b"]) < 0.6 * W * H]
        if not enc:
            continue
        p = min(enc, key=lambda m: _area(m["b"]))
        groups.setdefault(tuple(p["b"]), []).append(n)
    lines, used = [], set()
    for pb, members in sorted(groups.items(), key=lambda kv: (kv[0][1], kv[0][0])):
        inner = [c for c in cands if phone.inside(list(pb), c["b"])]
        its = [("i", n, n["b"]) for n in members] + [("c", c, c["b"]) for c in inner]
        if len(its) < 2:
            continue
        its.sort(key=lambda x: (x[2][1] // 40, x[2][0]))
        lines.append("묶음: " + " ".join(_item_text(x) for x in its))
        used.update(id(n) for n in members)
        if len(lines) >= MAX_GROUPS:
            break
    return lines, used


def render(ns, cands, mode):
    """(프롬프트 단락 또는 "", 단락에 들어간 글자 칸 id 모음 — info_lines에서 뺄 것)"""
    if mode not in ("pos", "parent", "both"):
        return "", set()
    infos = _info_nodes(ns, cands)
    lines, used = [], set()
    if mode in ("parent", "both"):
        l, u = _parent(ns, cands, infos)
        lines += l; used |= u
    if mode in ("pos", "both"):
        l, u = _pos(ns, cands, [n for n in infos if id(n) not in used])
        lines += l; used |= u
    if not lines:
        return "", set()
    head = "[같은 줄 · 묶음] 같은 높이(줄) 또는 같은 칸 안(묶음)에 있는 글자 '…'와 버튼 c번호, 왼 → 오른. 숫자만 있는 글자는 보통 그 줄 항목의 지금 값(인원 · 수량)"
    return head + "\n" + "\n".join(lines), used
