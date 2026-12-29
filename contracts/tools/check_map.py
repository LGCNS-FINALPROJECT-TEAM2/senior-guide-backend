"""C3 지도 파일 검사: 모양(JSON Schema) + 뜻(M1 ~ M9).

사용: python check_map.py <c3-connectome.schema.json> <지도 예시 폴더>
폴더의 manifest.json에 {file, expect: pass|fail}. pass는 통과해야, fail은 걸려야 성공.
발행 전 운영 서비스도 같은 규칙으로 검사해요(검사를 통과한 판만 발행 · 교체).

뜻 규칙
  M1 화면 key · 선 id가 겹치지 않음
  M2 선 · 업무 경로 · 완료 화면이 지도에 있는 화면만 가리킴
  M3 STOP 화면(못 읽는 보안 화면) · WAIT 화면(민감 화면, 0.6.0)에서 나가는 TAP · SCROLL · PICK_BY_USER 선이 없음(짚지 않음)
  M10 (0.7.0) 선의 target_slot은 그 업무 slots에 있는 이름만
  M4 빈칸 {x}는 그 업무의 slots에 있는 이름만(엔진이 만드는 값 RESERVED는 예외, 0.6.1: 날짜 값 · 홈 표시값). 날짜 값(date_*)은 그 업무 slots에 date가 있을 때만(0.6.2). 0.7.0: date_md 추가
  M5 업무 경로의 다음 화면은 선을 따라 갈 수 있음(앞 화면이 STOP이면 어르신이 직접 가므로 예외. WAIT 화면은 WAIT 선으로 이어 둠)
  M6 완료 조건 after 화면이 경로에서 완료 화면보다 앞
  M7 CONFIRM 화면(결제 · 송금 화면으로 들어가는 버튼이 있는 화면)에서 나가는 TAP은 confirm: true(말하고 확인 뒤 짚기)
  M8 (0.6.0) WAIT PAYMENT · TRANSFER 화면으로 들어가는 TAP은 confirm: true
  M9 (0.6.2) confirm: true 선은 important: false가 아님(확인받는 단계는 말풍선을 빼지 않음)
"""
import json
import pathlib
import re
import sys
from collections import deque

from jsonschema import Draft202012Validator

NO_TAP = ("TAP", "SCROLL", "PICK_BY_USER")  # M3: STOP · WAIT 화면에서 나가면 안 되는 선 (우진님 리뷰 12/17: 둘이 같은 목록)

SLOT = re.compile(r"\{([a-z][a-z0-9_]*)\}")
# 업무 slot이 아니라 엔진이 안내 순간 만드는 빈칸 (0.6.1, 커넥톰 명세서 v1.0 「날짜 슬롯 처리」 · 「홈 표시값」, 이름은 [안])
RESERVED = {
    "button_text",  # 짚을 버튼의 화면 글자
    "date_home", "date_ym", "date_d", "date_say",  # slot date에서 만듦
    "date_md",  # (C3 0.7.0 · 서현님 · 우진님 12/22) 달력 칸 찾기용 「1월 5일」(연도 없음). date_say는 읽어 주는 말 「2027년 1월 5일」
    "home_departure", "home_passengers", "home_seat",  # 예매 홈 칸에서 읽음
}
# (0.6.2 · 박준우 #25 리뷰) 날짜 빈칸은 slot date에서 만드니 그 업무 slots에 date가 있을 때만 허용
DATE_RESERVED = {"date_home", "date_ym", "date_d", "date_say", "date_md"}


def strings(x):
    if isinstance(x, str):
        yield x
    elif isinstance(x, dict):
        for v in x.values():
            yield from strings(v)
    elif isinstance(x, list):
        for v in x:
            yield from strings(v)


def semantics(m):
    errs = []
    keys = [s["key"] for s in m["screens"]]
    ids = [e["id"] for e in m["edges"]]
    for name, xs in (("화면 key", keys), ("선 id", ids)):
        dup = {x for x in xs if xs.count(x) > 1}
        if dup:
            errs.append(f"M1 {name} 겹침: {sorted(dup)}")
    known = set(keys)
    risk = {s["key"] for s in m["screens"] if s["risk"] == "STOP"}
    wait = {s["key"] for s in m["screens"] if s["risk"] == "WAIT"}
    money = {s["key"] for s in m["screens"] if s["risk"] == "WAIT" and s.get("sensitive_kind") in ("PAYMENT", "TRANSFER")}
    confirm = {s["key"] for s in m["screens"] if s["risk"] == "CONFIRM"}
    feats = {f["key"]: f for f in m["features"]}
    all_slots = {s for f in m["features"] for s in f.get("slots", [])}

    for e in m["edges"]:
        for end in ("from", "to"):
            if e[end] not in known:
                errs.append(f"M2 선 {e['id']}.{end} = {e[end]} 없는 화면")
        if e["from"] in risk and e["action"] in NO_TAP:
            errs.append(f"M3 선 {e['id']}: STOP 화면 {e['from']}에서 {e['action']}")
        if e["from"] in wait and e["action"] in NO_TAP:
            errs.append(f"M3 선 {e['id']}: WAIT 화면 {e['from']}에서 {e['action']}(민감 화면은 짚지 않음)")
        if e["to"] in money and e["action"] == "TAP" and not e.get("confirm"):
            errs.append(f"M8 선 {e['id']}: 결제 · 송금 화면 {e['to']}으로 들어가는 TAP에 confirm 없음")
        if e["from"] in confirm and e["action"] == "TAP" and not e.get("confirm"):
            errs.append(f"M7 선 {e['id']}: CONFIRM 화면 {e['from']}에서 confirm 없이 TAP")
        if e.get("confirm") and e.get("important") is False:
            errs.append(f"M9 선 {e['id']}: confirm 선은 important false 안 됨(말풍선을 빼지 않음)")
        allowed = set(feats[e["feature"]].get("slots", [])) if e.get("feature") in feats else all_slots
        for s in strings({k: v for k, v in e.items() if k in ("say", "selector", "repeat_until")}):
            for slot in SLOT.findall(s):
                if slot not in allowed and (slot not in RESERVED or (slot in DATE_RESERVED and "date" not in allowed)):
                    errs.append(f"M4 선 {e['id']}: 빈칸 {{{slot}}}가 업무 slots에 없음")
        if e.get("target_slot") is not None and e["target_slot"] not in allowed:
            errs.append(f"M10 선 {e['id']}: target_slot {e['target_slot']}가 업무 slots에 없음")
        if e.get("feature") and e["feature"] not in feats:
            errs.append(f"M2 선 {e['id']}.feature = {e['feature']} 없는 업무")

    nxt = {}
    for e in m["edges"]:
        nxt.setdefault(e["from"], set()).add(e["to"])

    def reachable(a, b):
        seen, q = {a}, deque([a])
        while q:
            x = q.popleft()
            if x == b:
                return True
            for y in nxt.get(x, ()):
                if y not in seen:
                    seen.add(y)
                    q.append(y)
        return False

    for f in m["features"]:
        route = f["route"]
        for k in route + [f["done"]["screen"]] + ([f["done"]["after"]] if "after" in f["done"] else []):
            if k not in known:
                errs.append(f"M2 업무 {f['key']}: 없는 화면 {k}")
        for a, b in zip(route, route[1:]):
            if a in known and b in known and a not in risk and not reachable(a, b):
                errs.append(f"M5 업무 {f['key']}: {a} → {b} 가는 선이 없음")
        d = f["done"]
        if "after" in d and d["after"] in route and d["screen"] in route:
            if route.index(d["after"]) >= route.index(d["screen"]):
                errs.append(f"M6 업무 {f['key']}: after {d['after']}가 완료 {d['screen']}보다 앞이 아님")
    return errs


def main(schema_path, folder):
    schema = json.loads(pathlib.Path(schema_path).read_text(encoding="utf-8"))
    v = Draft202012Validator(schema)
    folder = pathlib.Path(folder)
    manifest = json.loads((folder / "manifest.json").read_text(encoding="utf-8"))
    bad = 0
    for item in manifest:
        m = json.loads((folder / item["file"]).read_text(encoding="utf-8"))
        errs = [f"모양: {'/'.join(map(str, e.path))} {e.message}" for e in v.iter_errors(m)]
        if not errs:
            errs = semantics(m)
        ok = (not errs) if item["expect"] == "pass" else bool(errs)
        bad += not ok
        print(("통과" if ok else "실패"), item["file"], f"({item['expect']})")
        for e in errs[:5]:
            print("    ", e)
    print(f"{len(manifest) - bad}/{len(manifest)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2]))
