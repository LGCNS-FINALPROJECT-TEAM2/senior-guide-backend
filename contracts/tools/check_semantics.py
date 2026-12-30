"""C2 예시 뜻 검사: 모양(JSON Schema)으로는 못 잡는 규칙을 요청 · 응답 한 쌍으로 확인.

쓰는 법: python contracts/tools/check_semantics.py contracts/examples/korail-ai
- manifest.json의 응답 항목에 `"pair": "<요청 파일>"`이 있으면 그 둘을 같이 봐요
- `"expect": "semantic_fail"`이면 **일부러 틀린 예시** — 문제를 하나 이상 찾아야 통과
- `"expect": "schema_fail"`은 check_examples.py 몫이라 건너뜀
- 서버(Spring) 의미 검사 · AI 서비스 자체 검사와 **같은 규칙**이에요. 규칙을 바꾸면 세 곳 다
- 필요: 표준 라이브러리만

규칙 (AI-02 v1.0 + C2 0.2.0 ~ 0.6.0)
  S1 clarify면 clarify.about은 missing 안에
  S2 kind add · modify는 phase guiding에서만, cancel은 clarifying · guiding에서만
  S3 out_of_scope: idle이면 goal null, clarifying · guiding이면 goal = 입력 goal 그대로
  S4 입력 goal이 null이면 changes는 []
  S5 changes = 입력 · 출력 slots 차이(add · set · remove 값까지). package · task는 changes에 없음.
     (0.7.0) 한 값 ↔ 목록은 항목 하나짜리 목록으로 봄. 안내 중 다른 앱 · 할 일을 새로 요청하면(kind new) changes는 []
     같은 slot 변경은 모두 봄 · 목록 slot은 항목마다 add · remove(전체 set 금지) · 한 값 slot은 변경 하나만 (규칙 14)
  S6 book_ticket 칸 타입: 값이 있을 때만(칸 없음 · null은 통과) date YYYY-MM-DD · time HH:MM · passengers 1 이상 정수 ·
     departure · arrival 글자. (0.6.0) 모든 칸 선택 — ready여도 필수 칸 없음(PLT-01 ③ · SFR-016 말하지 않은 값은 되묻지 않음)
  S7 pick TAP이면 pick은 candidates[].idx 중 하나
  S8 새 값 없는 modify + clarify: 되묻는 slot(missing에 있고 입력 goal에 있던 slot)은 값 그대로 · 그 slot 변경 없음
     (다른 slot이 실제로 바뀌는 건 막지 않음. 준우님 PR #9 3차 리뷰)
  S9 (0.6.0) goal.package null: 출력은 status clarify + missing에 package일 때만(또는 앱을 되묻던 중 out_of_scope가 입력 goal을 그대로 돌려줄 때) · 입력은 phase clarifying + asked package일 때만 ·
     pick 입력 goal은 늘 글자 (스키마에도 있지만 서버가 같은 규칙을 코드로 가지도록 여기에도)
  S10 (0.6.0) meta.llm_latency_ms가 있으면 latency_ms 이하 (모델 시간은 전체 시간 안에 있음)
  S11 (0.6.7 · 우진님 #30 12/22) 새 요청(kind new) + clarify면 clarify.about과 missing의 모든 값(0.6.8)은 package · task만.
     말하지 않은 slot(날짜 · 인원 · 출발역 등)은 되묻지 않고 화면에서 고름. 이미 정한 값을 바꾸는 modify(ok07)는 예외
  S9 · S12 (0.7.0 · 목록 밖 앱 이름) goal.app_name이 글자면 package null 허용(출력은 ready이거나 입력 goal 그대로인 out_of_scope만, 입력은 어느 phase든) ·
     ready(new · add · modify)는 goal.package와 goal.app_name 중 하나만 글자 · task null = 앱 열기만이라 new에서만(add · modify는 글자) ·
     pick 입력 goal에는 app_name 없음 (둘 중 하나만 · add · modify task · S9 좁히기는 준우님 #41 12/23)
  S13 (0.7.0) reselect_seat true는 guiding의 modify + ready에서만, 입력 할 일은 book_ticket, package · task 그대로(slot은 같이 바뀔 수 있고 그때는 S5대로 changes에 적음)
  S14 (0.7.0) pick_targets는 모두 candidates[].idx 중 enabled가 false가 아닌 것
  /analyze (0.7.1) 200의 요청은 A1 ~ A4를 지켜야 하고, 400의 요청은 하나 이상 어겨야 함
  A1 맨 위에 보내면 안 되는 이름(ANALYZE_BANNED)이 없음 · external_ai는 false가 아님
  A2 candidates[].idx가 겹치지 않음
  A3 image.data는 base64이고 머리글이 image.format과 같음
  A4 후보 좌표가 사진 밖이면(줄인 사진) screen이 있음 (부르기 전 서버 몫, 400 규칙은 아님)
  A5 screen.pick_by_user true면 edges는 []
  A6 elements[].idx · unsure[].idx는 null이거나 candidates[].idx 중 하나
"""
import base64
import binascii
import datetime
import json
import pathlib
import re
import sys
from collections import Counter

def _has(s, k):
    """값이 있는 칸만 검사 (0.6.0: 모든 slot 선택, 칸 없음 · null = 말하지 않음)"""
    return s.get(k) is not None


def check_goal_types(goal, where):
    probs = []
    if not isinstance(goal, dict) or goal.get("task") != "book_ticket":
        return probs
    s = goal.get("slots") or {}
    if _has(s, "date"):
        try:
            datetime.date.fromisoformat(s["date"])
            if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", s["date"]):
                raise ValueError
        except (TypeError, ValueError):
            probs.append(f"S6 {where}.slots.date가 YYYY-MM-DD가 아님: {s['date']!r}")
    if _has(s, "time") and not re.fullmatch(r"([01]\d|2[0-3]):[0-5]\d", str(s["time"])):
        probs.append(f"S6 {where}.slots.time이 HH:MM이 아님: {s['time']!r}")
    if _has(s, "passengers") and not (isinstance(s["passengers"], int) and not isinstance(s["passengers"], bool) and s["passengers"] >= 1):
        probs.append(f"S6 {where}.slots.passengers가 1 이상 정수가 아님: {s['passengers']!r}")
    for k in ("departure", "arrival"):
        if _has(s, k) and not (isinstance(s[k], str) and s[k].strip()):
            probs.append(f"S6 {where}.slots.{k}가 빈 글자 · 글자가 아님 (말하지 않았으면 칸을 빼거나 null)")
    return probs


def _package_null(goal):
    return isinstance(goal, dict) and "package" in goal and goal["package"] is None


def _app_name(goal):
    """(0.7.0) 목록 밖 앱 이름이 글자로 있는지"""
    return isinstance(goal, dict) and isinstance(goal.get("app_name"), str) and bool(goal["app_name"].strip())


def check_package_null(q, a):
    """S9 (0.6.0): 앱을 모를 때만 goal.package null. (0.7.0) 목록 밖 앱 이름(app_name)이 있으면 허용"""
    probs = []
    if _package_null(a.get("goal")) and _app_name(a.get("goal")) and (
            a.get("status") == "ready" or (a.get("status") == "out_of_scope" and a.get("goal") == q.get("goal"))):
        pass  # 0.7.0: 목록 밖 앱 이름으로 ready, 또는 하던 goal을 그대로 돌려준 out_of_scope
    elif _package_null(a.get("goal")):
        if a.get("status") == "out_of_scope":
            # 앱을 되묻던 중 범위 밖 말: 입력 goal을 그대로 돌려줄 때만 (우진님 리뷰 12/17)
            if q.get("phase") != "clarifying" or q.get("asked") != "package" or a.get("goal") != q.get("goal"):
                probs.append("S9 out_of_scope의 goal.package null은 clarifying + asked package이고 입력 goal 그대로일 때만")
        elif a.get("status") != "clarify" or "package" not in (a.get("missing") or []):
            probs.append(f"S9 출력 goal.package가 null인데 status {a.get('status')!r} · missing {a.get('missing')} "
                         "(clarify + missing에 package일 때만)")
    if _package_null(q.get("goal")) and not _app_name(q.get("goal")):
        if q.get("phase") != "clarifying" or q.get("asked") != "package":
            probs.append(f"S9 입력 goal.package가 null인데 phase {q.get('phase')!r} · asked {q.get('asked')!r} "
                         "(clarifying + asked package일 때만)")
    return probs


def check_ready_target(a):
    """S12 (0.7.0): 앱은 package · app_name 중 하나만. ready(new · add · modify)는 앱이 있어야 하고, task null(앱 열기만)은 new에서만"""
    probs = []
    g = a.get("goal")
    named = isinstance(g, dict) and isinstance(g.get("app_name"), str)
    if named and not g["app_name"].strip():
        probs.append("S12 goal.app_name이 공백뿐")
    if named and isinstance(g.get("package"), str):
        probs.append("S12 goal.package와 goal.app_name이 둘 다 있음 (지원 앱이면 package만)")
    if a.get("status") != "ready" or a.get("kind") not in ("new", "add", "modify"):
        return probs
    if not isinstance(g, dict) or not (isinstance(g.get("package"), str) or _app_name(g)):
        probs.append("S12 ready인데 앱이 없음: goal.package도 goal.app_name도 없음 (task는 new면 null이어도 됨 = 앱 열기만)")
    if a.get("kind") in ("add", "modify") and not (isinstance(g, dict) and isinstance(g.get("task"), str)):
        probs.append(f"S12 kind {a.get('kind')} + ready인데 goal.task가 글자가 아님 (앱 열기만은 new에서만)")
    return probs


def check_reselect_seat(q, a):
    """S13 (0.7.0): 좌석 다시 고르기는 안내 중인 기차표 예매의 modify + ready에서만, 앱 · 할 일은 그대로"""
    if a.get("reselect_seat") is not True:
        return []
    probs = []
    before, after = q.get("goal") or {}, a.get("goal") or {}
    if q.get("phase") != "guiding" or a.get("kind") != "modify" or a.get("status") != "ready":
        probs.append("S13 reselect_seat는 guiding의 modify + ready에서만")
    if before.get("task") != "book_ticket":
        probs.append(f"S13 reselect_seat인데 하던 할 일이 book_ticket이 아님: {before.get('task')!r}")
    if any(before.get(k) != after.get(k) for k in ("package", "task")):
        probs.append("S13 reselect_seat인데 앱 · 할 일이 바뀜 (하던 목표 그대로)")
    return probs


def check_meta(a):
    """S10 (0.6.0): 모델 호출 시간은 AI 서비스 전체 처리 시간 안"""
    m = a.get("meta") or {}
    ml, tl = m.get("llm_latency_ms"), m.get("latency_ms")
    if isinstance(ml, int) and isinstance(tl, int) and ml > tl:
        return [f"S10 meta.llm_latency_ms {ml}가 latency_ms {tl}보다 큼"]
    return []


def _key(v):
    """목록 항목 비교용 키 (객체 항목도 비교되게)"""
    return json.dumps(v, ensure_ascii=False, sort_keys=True)


def _is_list_slot(before, after, slot):
    return isinstance(before.get(slot), list) or isinstance(after.get(slot), list)


def check_changes(before, after, changes):
    """S5: changes가 입력 → 출력 slots 변화를 빠짐 · 남음 없이 설명하는지 (AI-02 규칙 14)

    - 같은 slot의 변경은 모두 모아서 봐요(마지막 것만 보지 않음)
    - 목록 slot: 항목마다 add(value = 더한 항목) · remove(before = 뺀 항목).
      더한 항목들 = 출력 − 입력, 뺀 항목들 = 입력 − 출력 (같은 항목 여러 개도 셈). 목록 전체 set은 금지.
      입력에 없던 목록 slot은 빈 목록에서, 출력에서 사라진 목록 slot은 빈 목록으로 본 것과 같음.
      (0.7.0) 한쪽만 목록이면 한 값은 항목 하나짜리 목록과 같음: 「짜장면」 → ["짜장면", "탕수육"]은 add 탕수육 하나
    - 한 값 slot: 변경은 하나만. 없던 칸 → add, 있던 칸 값 바뀜 → set(before 포함), 칸 없어짐 → remove
    """
    # C2 0.6.0에서 slot 생략과 null은 모두 말하지 않은 값이다.
    before = {k: v for k, v in before.items() if v is not None}
    after = {k: v for k, v in after.items() if v is not None}
    probs = []
    by_slot = {}
    for c in changes:
        s = c.get("slot")
        if s in ("package", "task"):
            probs.append(f"S5 changes에 {s}가 있음(slot만 적음)")
            continue
        by_slot.setdefault(s, []).append(c)

    for slot in sorted(set(before) | set(after) | set(by_slot), key=str):
        cs = by_slot.get(slot, [])
        b, a = before.get(slot), after.get(slot)
        if _is_list_slot(before, after, slot):
            # (0.7.0) 한쪽만 목록이면 한 값은 항목 하나짜리 목록으로 봄(메뉴 하나는 글자, 더하면 목록)
            b, a = ([] if v is None else v if isinstance(v, list) else [v] for v in (b, a))
            want_add = Counter(_key(x) for x in a) - Counter(_key(x) for x in b)
            want_rm = Counter(_key(x) for x in b) - Counter(_key(x) for x in a)
            got_add, got_rm = Counter(), Counter()
            for c in cs:
                op = c.get("op")
                if op == "add":
                    if isinstance(c.get("value"), list):
                        probs.append(f"S5 {slot} add의 value가 목록 (목록 slot은 항목 하나씩)")
                    got_add[_key(c.get("value"))] += 1
                elif op == "remove":
                    if isinstance(c.get("before"), list):
                        probs.append(f"S5 {slot} remove의 before가 목록 (목록 slot은 항목 하나씩)")
                    got_rm[_key(c.get("before"))] += 1
                else:
                    probs.append(f"S5 {slot}은 목록 slot이라 {op} 금지 (항목마다 add · remove)")
            if got_add != want_add:
                probs.append(f"S5 {slot} add 항목 {sorted(got_add.elements())} ≠ 실제로 더해진 {sorted(want_add.elements())}")
            if got_rm != want_rm:
                probs.append(f"S5 {slot} remove 항목 {sorted(got_rm.elements())} ≠ 실제로 빠진 {sorted(want_rm.elements())}")
            continue

        # 한 값 slot
        if slot not in before and slot in after:
            op, need_b, need_v = "add", None, a
        elif slot in before and slot not in after:
            op, need_b, need_v = "remove", b, None
        elif slot in before and b != a:
            op, need_b, need_v = "set", b, a
        else:
            op = None
        if op is None:
            if cs:
                probs.append(f"S5 changes의 {slot}은 실제로 안 바뀜")
            continue
        if not cs:
            probs.append(f"S5 {slot}이 바뀌었는데 changes에 없음 ({op})")
            continue
        if len(cs) > 1:
            probs.append(f"S5 {slot}은 한 값 slot인데 변경이 {len(cs)}개 (하나만)")
        for c in cs:
            if c.get("op") != op:
                probs.append(f"S5 {slot} op가 {c.get('op')} (실제 차이는 {op})")
                continue
            if op in ("add", "set") and c.get("value") != need_v:
                probs.append(f"S5 {slot} value {c.get('value')!r} ≠ 출력 goal {need_v!r}")
            if op in ("set", "remove") and c.get("before") != need_b:
                probs.append(f"S5 {slot} before {c.get('before')!r} ≠ 입력 goal {need_b!r}")
    return probs


def check_keep_asked(q, a):
    """S8: 「다른 날로 바꿀래」처럼 새 값 없이 되묻는 modify + clarify면, 되묻는 slot의 기존 값을 지우거나 바꾸지 않음.
    goal 전체를 같게 강제하지 않고 되묻는 slot만 봐요(다른 slot은 실제로 바뀔 수 있음)."""
    probs = []
    if a.get("kind") != "modify" or a.get("status") != "clarify":
        return probs
    in_s = (q.get("goal") or {}).get("slots") or {}
    out_s = (a.get("goal") or {}).get("slots") or {} if isinstance(a.get("goal"), dict) else {}
    asked = [m for m in (a.get("missing") or []) if m not in ("task", "package") and m in in_s]
    for slot in asked:
        if slot not in out_s:
            probs.append(f"S8 되묻는 {slot}의 기존 값을 지움 (새 값을 받기 전엔 그대로)")
        elif out_s[slot] != in_s[slot]:
            probs.append(f"S8 되묻는 {slot} 값을 바꿈 {in_s[slot]!r} → {out_s[slot]!r} (새 값을 받기 전엔 그대로)")
        if any(c.get("slot") == slot for c in a.get("changes") or []):
            probs.append(f"S8 되묻는 {slot}의 변경 내역이 있음 (새 값을 받은 뒤 기록)")
    return probs


def is_other_job(q, a):
    """S5 예외(0.7.0 · 준우님): 안내 중 다른 앱이나 할 일을 새로 요청(kind new)하면 바꾸기가 아니라 새 목표라 changes는 []"""
    before, after = q.get("goal"), a.get("goal")
    return (q.get("phase") == "guiding" and a.get("kind") == "new" and isinstance(before, dict) and isinstance(after, dict)
            and any(before.get(k) != after.get(k) for k in ("package", "task")))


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
    if is_other_job(q, a):
        if changes:
            probs.append("S5 안내 중 다른 앱 · 할 일을 새로 요청했는데 changes가 비어 있지 않음 (새 목표라 [])")
    elif in_goal is not None and isinstance(out_goal, dict) and kind != "cancel":
        probs += check_changes(in_goal.get("slots") or {}, out_goal.get("slots") or {}, changes)
    else:
        for c in changes:
            if c.get("slot") in ("package", "task"):
                probs.append(f"S5 changes에 {c.get('slot')}가 있음(slot만 적음)")
    # S6
    probs += check_goal_types(in_goal, "입력 goal")
    probs += check_goal_types(out_goal, "출력 goal")
    # S8
    probs += check_keep_asked(q, a)
    # S11
    if kind == "new" and status == "clarify" and isinstance(a.get("clarify"), dict):
        about = a["clarify"].get("about")
        if about not in ("package", "task"):
            probs.append(f"S11 새 요청에서 {about!r}를 되물음 (새 요청은 package · task만, 나머지는 화면에서 고름)")
        extra = [m for m in (a.get("missing") or []) if m not in ("package", "task")]
        if extra:
            probs.append(f"S11 새 요청의 missing에 {extra}가 있음 (새 요청은 package · task만, 나머지는 화면에서 고름)")
    # S9 · S10
    probs += check_package_null(q, a)
    probs += check_ready_target(a)
    probs += check_reselect_seat(q, a)
    probs += check_meta(a)
    return probs


def check_pick(q, a):
    probs = []
    if a.get("action") == "TAP":
        idxs = {c.get("idx") for c in q.get("candidates") or []}
        if a.get("pick") not in idxs:
            probs.append(f"S7 pick {a.get('pick')}이 candidates {sorted(idxs)}에 없음")
    if a.get("pick_targets"):
        ok = {c.get("idx") for c in q.get("candidates") or [] if c.get("enabled") is not False}
        wrong = [i for i in a["pick_targets"] if i not in ok]
        if wrong:
            probs.append(f"S14 pick_targets {wrong}이 고를 수 있는 candidates {sorted(ok)}에 없음")
    probs += check_goal_types(q.get("goal"), "입력 goal")
    goal = q.get("goal")
    if isinstance(goal, dict) and not isinstance(goal.get("package"), str):
        probs.append("S9 pick 입력 goal.package는 늘 글자 (null 안 됨)")
    if isinstance(goal, dict) and goal.get("app_name") is not None:
        probs.append("S12 pick 입력 goal에는 app_name이 없음 (0.7.0, 지원 앱만 /pick)")
    probs += check_meta(a)
    return probs


ANALYZE_BANNED = ("text", "goal", "user_id", "user", "phone", "account", "device", "history", "slots")


def check_analyze_request(q):
    """A1 ~ A3 (0.7.1): AI 서비스가 모델을 부르지 않고 400으로 거절하는 요청"""
    probs = [f"A1 맨 위에 보내면 안 되는 이름 {k!r}" for k in ANALYZE_BANNED if k in q]
    if q.get("external_ai") is False:
        probs.append("A1 external_ai가 false")
    idxs = [c.get("idx") for c in q.get("candidates") or []]
    if len(idxs) != len(set(idxs)):
        probs.append(f"A2 candidates idx가 겹침 {idxs}")
    image = q.get("image") or {}
    try:
        raw = base64.b64decode(image.get("data") or "", validate=True)
    except (binascii.Error, ValueError):
        return probs + ["A3 image.data가 base64가 아님"]
    real = "jpeg" if raw[:3] == b"\xff\xd8\xff" else "webp" if raw[:4] == b"RIFF" and raw[8:12] == b"WEBP" else None
    if real != image.get("format"):
        probs.append(f"A3 image.data 머리글({real})이 format({image.get('format')})과 다름")
    return probs


def check_analyze(q, a, status=200):
    probs = check_analyze_request(q)
    if status == 400:
        return [] if probs else ["400인데 요청에 거절할 이유(A1 ~ A3)가 없음"]
    if status != 200:
        return probs
    image = q.get("image") or {}
    outside = any(b[2] > image.get("width", 0) or b[3] > image.get("height", 0)
                  for b in (c.get("bounds") for c in q.get("candidates") or []) if b)
    if outside and not q.get("screen"):
        probs.append("A4 후보 좌표가 사진 밖(줄인 사진)인데 screen이 없음")
    if (a.get("screen") or {}).get("pick_by_user") and a.get("edges"):
        probs.append("A5 pick_by_user true인데 edges가 있음")
    ok = {c.get("idx") for c in q.get("candidates") or []} | {None}
    wrong = [e.get("idx") for k in ("elements", "unsure") for e in a.get(k) or [] if e.get("idx") not in ok]
    if wrong:
        probs.append(f"A6 idx {wrong}이 candidates에 없음")
    return probs + check_meta(a)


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
        if m["operationId"] == "aiAnalyze":
            probs = check_analyze(q, a, m.get("httpStatus", 200))
        else:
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
