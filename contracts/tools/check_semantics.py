"""C2 예시 뜻 검사: 모양(JSON Schema)으로는 못 잡는 규칙을 요청 · 응답 한 쌍으로 확인.

쓰는 법: python contracts/tools/check_semantics.py contracts/examples/korail-ai
- manifest.json의 응답 항목에 `"pair": "<요청 파일>"`이 있으면 그 둘을 같이 봐요
- `"expect": "semantic_fail"`이면 **일부러 틀린 예시** — 문제를 하나 이상 찾아야 통과
- `"expect": "schema_fail"`은 check_examples.py 몫이라 건너뜀
- 서버(Spring) 의미 검사 · AI 서비스 자체 검사와 **같은 규칙**이에요. 규칙을 바꾸면 세 곳 다
- 필요: 표준 라이브러리만

규칙 (AI-02 v1.0 + C2 0.2.0)
  S1 clarify면 clarify.about은 missing 안에
  S2 kind add · modify는 phase guiding에서만, cancel은 clarifying · guiding에서만
  S3 out_of_scope: idle이면 goal null, clarifying · guiding이면 goal = 입력 goal 그대로
  S4 입력 goal이 null이면 changes는 []
  S5 changes = 입력 · 출력 slots 차이(add · set · remove 값까지). package · task는 changes에 없음
  S6 book_ticket 칸 타입: date YYYY-MM-DD · time HH:MM · passengers 1 이상 정수 · ready면 departure · arrival · date 필수
  S7 pick TAP이면 pick은 candidates[].idx 중 하나
"""
import datetime
import json
import pathlib
import re
import sys

BOOK_REQUIRED = ("departure", "arrival", "date")


def check_goal_types(goal, where, ready=False):
    probs = []
    if not isinstance(goal, dict) or goal.get("task") != "book_ticket":
        return probs
    s = goal.get("slots") or {}
    if "date" in s:
        try:
            datetime.date.fromisoformat(s["date"])
            if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", s["date"]):
                raise ValueError
        except (TypeError, ValueError):
            probs.append(f"S6 {where}.slots.date가 YYYY-MM-DD가 아님: {s['date']!r}")
    if "time" in s and s["time"] is not None and not re.fullmatch(r"([01]\d|2[0-3]):[0-5]\d", str(s["time"])):
        probs.append(f"S6 {where}.slots.time이 HH:MM이 아님: {s['time']!r}")
    if "passengers" in s and not (isinstance(s["passengers"], int) and not isinstance(s["passengers"], bool) and s["passengers"] >= 1):
        probs.append(f"S6 {where}.slots.passengers가 1 이상 정수가 아님: {s['passengers']!r}")
    for k in ("departure", "arrival"):
        if k in s and not isinstance(s[k], str):
            probs.append(f"S6 {where}.slots.{k}가 글자가 아님")
    if ready:
        for k in BOOK_REQUIRED:
            if s.get(k) in (None, ""):
                probs.append(f"S6 ready인데 필수 칸 {k}가 없음")
    return probs


def slot_diff(before, after):
    """입력 · 출력 slots 차이 → {slot: (op, before, after)}"""
    out = {}
    for k in set(before) | set(after):
        if k not in before:
            out[k] = ("add", None, after[k])
        elif k not in after:
            out[k] = ("remove", before[k], None)
        elif before[k] != after[k]:
            out[k] = ("set", before[k], after[k])
    return out


def check_intent(q, a):
    probs = []
    phase, kind, status = q.get("phase"), a.get("kind"), a.get("status")
    in_goal, out_goal = q.get("goal"), a.get("goal")
    # S1
    if status == "clarify" and isinstance(a.get("clarify"), dict):
        if a["clarify"].get("about") not in (a.get("missing") or []):
            probs.append(f"S1 clarify.about {a['clarify'].get('about')!r}가 missing {a.get('missing')}에 없음")
    # S2
    if kind in ("add", "modify") and phase != "guiding":
        probs.append(f"S2 kind {kind}는 guiding에서만 (지금 {phase})")
    if kind == "cancel" and phase not in ("clarifying", "guiding"):
        probs.append(f"S2 kind cancel은 clarifying · guiding에서만 (지금 {phase})")
    # S3
    if status == "out_of_scope":
        if phase == "idle" and out_goal is not None:
            probs.append("S3 idle의 out_of_scope는 goal null")
        if phase in ("clarifying", "guiding") and out_goal != in_goal:
            probs.append(f"S3 {phase}의 out_of_scope는 입력 goal을 그대로 둬야 함")
    changes = a.get("changes") or []
    # S4
    if in_goal is None and changes:
        probs.append("S4 입력 goal이 null(처음 요청)인데 changes가 비어 있지 않음")
    # S5
    for c in changes:
        if c.get("slot") in ("package", "task"):
            probs.append(f"S5 changes에 {c.get('slot')}가 있음(slot만 적음)")
    if in_goal is not None and isinstance(out_goal, dict) and kind != "cancel":
        diff = slot_diff(in_goal.get("slots") or {}, out_goal.get("slots") or {})
        got = {c.get("slot"): c for c in changes}
        for slot, (op, b, v) in diff.items():
            c = got.get(slot)
            if c is None:
                probs.append(f"S5 {slot}이 바뀌었는데 changes에 없음 ({op})")
                continue
            if c.get("op") != op:
                probs.append(f"S5 {slot} op가 {c.get('op')} (실제 차이는 {op})")
            if op in ("add", "set") and c.get("value") != v:
                probs.append(f"S5 {slot} value {c.get('value')!r} ≠ 출력 goal {v!r}")
            if op in ("set", "remove") and c.get("before") != b:
                probs.append(f"S5 {slot} before {c.get('before')!r} ≠ 입력 goal {b!r}")
        for slot in got:
            if slot not in diff and slot not in ("package", "task"):
                probs.append(f"S5 changes의 {slot}은 실제로 안 바뀜")
    # S6
    probs += check_goal_types(in_goal, "입력 goal")
    probs += check_goal_types(out_goal, "출력 goal", ready=(status == "ready" and kind != "cancel"))
    return probs


def check_pick(q, a):
    probs = []
    if a.get("action") == "TAP":
        idxs = {c.get("idx") for c in q.get("candidates") or []}
        if a.get("pick") not in idxs:
            probs.append(f"S7 pick {a.get('pick')}이 candidates {sorted(idxs)}에 없음")
    probs += check_goal_types(q.get("goal"), "입력 goal")
    return probs


def main(ex_dir):
    ex_dir = pathlib.Path(ex_dir)
    manifest = json.loads((ex_dir / "manifest.json").read_text(encoding="utf-8"))
    load = lambda f: json.loads((ex_dir / f).read_text(encoding="utf-8"))
    fails = checked = 0
    for m in manifest:
        if m.get("expect") == "schema_fail" or m["kind"] != "response" or "pair" not in m:
            continue
        checked += 1
        q, a = load(m["pair"]), load(m["file"])
        probs = check_intent(q, a) if m["operationId"] == "aiIntent" else check_pick(q, a)
        if m.get("expect") == "semantic_fail":
            if probs:
                print(f"ok   {m['file']} 틀린 예시를 잡음 → {probs[0]}")
            else:
                fails += 1
                print(f"FAIL {m['file']} 틀린 예시인데 못 잡음")
        elif probs:
            fails += 1
            for p in probs:
                print(f"FAIL {m['file']} (짝 {m['pair']}): {p}")
        else:
            print(f"ok   {m['file']} (짝 {m['pair']})")
    print(f"\n뜻 검사 {checked}쌍 중 실패 {fails}")
    return 1 if fails else 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    sys.exit(main(sys.argv[1]))
