"""check_semantics S5(규칙 14) · S6 · S8 · S9 · S10 · S11 · S12(0.7.0) · A1 ~ A6(0.7.1) 단위 시험. 쓰는 법: python contracts/tools/test_check_semantics.py
PR #9 준우님 2차 리뷰(fd870bc 기준)의 확인 사례를 그대로 넣었어요."""
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).parent))
from check_semantics import ANALYZE_BANNED, check_analyze, check_analyze_request, check_changes, check_goal_types, check_intent, check_meta, check_package_null, check_pick, check_ready_target, check_reselect_seat  # noqa: E402


def add(v, slot="recipient"): return {"slot": slot, "op": "add", "value": v}
def rm(b, slot="recipient"): return {"slot": slot, "op": "remove", "before": b}
def st(v, b, slot="passengers"): return {"slot": slot, "op": "set", "value": v, "before": b}


class DirectPickAndSeat(unittest.TestCase):  # S13 · S14 (0.7.0)
    def seat(self, phase="guiding", task="book_ticket", out_task=None, kind="modify"):
        q = {"phase": phase, "goal": {"package": "p", "task": task, "slots": {}}}
        a = {"kind": kind, "status": "ready", "reselect_seat": True,
             "goal": {"package": "p", "task": out_task or task, "slots": {}}}
        return check_reselect_seat(q, a)

    def test_seat(self):
        self.assertEqual(self.seat(), [])
        for bad in ({"phase": "idle"}, {"task": "order_food"}, {"out_task": "check_ticket"}, {"kind": "add"}):
            self.assertNotEqual(self.seat(**bad), [], bad)

    def test_targets(self):
        q = {"goal": {"package": "p", "task": "t"}, "candidates": [{"idx": 0}, {"idx": 2, "enabled": False}]}
        for targets, ok in (([0], True), ([0, 9], False), ([2], False)):
            a = {"action": "PICK_BY_USER", "pick_mode": "EACH", "pick_targets": targets}
            self.assertEqual(check_pick(q, a) == [], ok, targets)


class Analyze(unittest.TestCase):  # A1 ~ A6 (0.7.1)
    def req(self, **k):
        q = {"image": {"format": "jpeg", "data": "/9j/4AAQ", "width": 100, "height": 200},
             "screen": {"w": 200, "h": 400}, "candidates": [{"idx": 1, "bounds": [0, 0, 150, 50]}, {"idx": 2}]}
        q.update(k)
        return q

    def test_request(self):
        self.assertEqual(check_analyze_request(self.req(external_ai=True, retry_hint=None, new_field=1)), [])
        for name in ANALYZE_BANNED:  # 값이 null이어도 거절
            self.assertNotEqual(check_analyze_request(self.req(**{name: None})), [], name)
        img = self.req()["image"]
        for bad in ({"external_ai": False}, {"candidates": [{"idx": 1}, {"idx": 1}]},
                    {"image": {**img, "data": "사진"}}, {"image": {**img, "data": "aGVsbG8="}},
                    {"image": {**img, "format": "webp"}}):
            self.assertNotEqual(check_analyze_request(self.req(**bad)), [], bad)
            self.assertEqual(check_analyze(self.req(**bad), {}, 400), [])
        self.assertNotEqual(check_analyze(self.req(), {}, 400), [])

    def test_response(self):
        ok = {"screen": {"pick_by_user": True}, "elements": [{"idx": 1}, {"idx": None}], "edges": [], "unsure": []}
        self.assertEqual(check_analyze(self.req(), ok), [])
        self.assertNotEqual(check_analyze(self.req(screen=None), ok), [])
        self.assertNotEqual(check_analyze(self.req(), {**ok, "edges": [{}]}), [])
        self.assertNotEqual(check_analyze(self.req(), {**ok, "elements": [{"idx": 9}]}), [])

    def test_selector_same_as_c3(self):  # 계약 C2의 target이 C3 Selector와 어긋나지 않게
        import json
        import yaml
        root = pathlib.Path(__file__).parent.parent
        c2 = yaml.safe_load((root / "c2-server-ai.openapi.yaml").read_text(encoding="utf-8"))
        c3 = json.loads((root / "c3-connectome.schema.json").read_text(encoding="utf-8"))["$defs"]["Selector"]
        out = c2["components"]["schemas"]["AnalyzeOutput"]["properties"]["edges"]["items"]["properties"]["target"]
        self.assertEqual(out["anyOf"], c3["anyOf"])
        self.assertEqual({k: v.get("enum") for k, v in out["properties"].items()},
                         {k: v.get("enum") for k, v in c3["properties"].items()})


class ListSlot(unittest.TestCase):
    def ok(self, b, a, ch): self.assertEqual(check_changes(b, a, ch), [])
    def bad(self, b, a, ch): self.assertNotEqual(check_changes(b, a, ch), [])

    def test_add_one(self):  # 리뷰 1 예시
        self.ok({"recipient": ["손녀"]}, {"recipient": ["손녀", "아들"]}, [add("아들")])

    def test_whole_set_rejected(self):  # 리뷰 1: 전체 set 금지
        self.bad({"recipient": ["손녀"]}, {"recipient": ["손녀", "아들"]},
                 [{"slot": "recipient", "op": "set", "value": ["손녀", "아들"], "before": ["손녀"]}])

    def test_add_two(self):  # 리뷰 2-1
        self.ok({"recipient": ["손녀"]}, {"recipient": ["손녀", "아들", "며느리"]}, [add("아들"), add("며느리")])

    def test_add_and_remove(self):  # 리뷰 2-2
        self.ok({"recipient": ["손녀", "아들"]}, {"recipient": ["손녀", "딸"]}, [rm("아들"), add("딸")])

    def test_wrong_then_right(self):  # 리뷰 2-3
        self.bad({"recipient": ["손녀"]}, {"recipient": ["손녀", "아들"]}, [add("딸"), add("아들")])

    def test_missing_one_of_two(self):
        self.bad({"recipient": ["손녀"]}, {"recipient": ["손녀", "아들", "며느리"]}, [add("아들")])

    def test_duplicate_items_counted(self):
        self.bad({"recipient": ["손녀"]}, {"recipient": ["손녀", "아들"]}, [add("아들"), add("아들")])

    def test_new_list_slot_from_nothing(self):  # 없던 목록 = 빈 목록에서 항목마다 add
        self.ok({}, {"recipient": ["손녀", "아들"]}, [add("손녀"), add("아들")])
        self.bad({}, {"recipient": ["손녀", "아들"]}, [add(["손녀", "아들"])])

    def test_object_items(self):
        it = {"menu": "짜장면", "quantity": 2}
        self.ok({"items": []}, {"items": [it]}, [add(it, "items")])

    def test_one_value_equals_one_item_list(self):  # 준우님 #41 12/24: 메뉴 하나는 글자, 더하면 목록
        one, two = {"menu": "짜장면"}, {"menu": ["짜장면", "탕수육"]}
        self.ok(one, two, [add("탕수육", "menu")])
        self.ok(two, one, [rm("탕수육", "menu")])
        self.ok({"recipient": ["손녀"]}, {"recipient": "손녀"}, [])
        self.bad(one, two, [])
        self.bad(one, two, [add("군만두", "menu")])
        self.bad(one, two, [st(["짜장면", "탕수육"], "짜장면", "menu")])
        self.bad(one, {"menu": ["짬뽕", "탕수육"]}, [add("탕수육", "menu")])

    def test_other_job_has_no_changes(self):  # 준우님 #41 12/24: 안내 중 새 요청은 changes []
        def run(kind, phase, package, task, changes):
            q = {"phase": phase, "goal": {"package": "p", "task": "t", "slots": {"date": "2026-12-05"}}}
            a = {"kind": kind, "status": "ready", "changes": changes,
                 "goal": {"package": package, "task": task, "slots": {"menu": "짜장면"}}}
            return [x for x in check_intent(q, a) if x.startswith("S5")]
        diff = [rm("2026-12-05", "date"), add("짜장면", "menu")]
        self.assertEqual(run("new", "guiding", "p2", "t2", []), [])
        self.assertEqual(run("new", "guiding", "p", "t2", []), [])
        self.assertNotEqual(run("new", "guiding", "p2", "t2", diff), [])
        self.assertNotEqual(run("new", "guiding", "p", "t", []), [])  # 같은 일이면 예외 아님
        self.assertNotEqual(run("modify", "guiding", "p", "t", []), [])
        self.assertNotEqual(run("new", "clarifying", "p2", "t2", []), [])


class ScalarSlot(unittest.TestCase):
    def test_null_and_omitted_are_unchanged(self):
        self.assertEqual(check_changes({}, {"time": None}, []), [])
        self.assertEqual(check_changes({"time": None}, {}, []), [])
        self.assertNotEqual(check_changes({}, {"time": None}, [add(None, "time")]), [])

    def test_value_to_null_requires_remove(self):
        before, after = {"time": "07:00"}, {"time": None}
        self.assertEqual(check_changes(before, after, [rm("07:00", "time")]), [])
        self.assertNotEqual(check_changes(before, after, [st(None, "07:00", "time")]), [])
        self.assertNotEqual(check_changes(before, after, []), [])

    def test_null_to_value_requires_add(self):
        before, after = {"time": None}, {"time": "07:00"}
        self.assertEqual(check_changes(before, after, [add("07:00", "time")]), [])
        self.assertNotEqual(check_changes(before, after, []), [])

    def test_only_null_is_omitted(self):
        for value in (0, False, ""):
            with self.subTest(value=value):
                self.assertNotEqual(check_changes({}, {"flag": value}, []), [])

    def test_set_ok(self):
        self.assertEqual(check_changes({"passengers": 2}, {"passengers": 3}, [st(3, 2)]), [])

    def test_conflicting_duplicates(self):  # 리뷰 2-4
        self.assertNotEqual(check_changes({"passengers": 2}, {"passengers": 3}, [st(4, 2), st(3, 2)]), [])

    def test_same_duplicates_also_rejected(self):
        self.assertNotEqual(check_changes({"passengers": 2}, {"passengers": 3}, [st(3, 2), st(3, 2)]), [])

    def test_unchanged_slot_in_changes(self):
        self.assertNotEqual(check_changes({"passengers": 2}, {"passengers": 2}, [st(2, 2)]), [])

    def test_package_task_not_allowed(self):
        self.assertNotEqual(check_changes({}, {}, [{"slot": "task", "op": "set", "value": "a", "before": "b"}]), [])


def _modify_clarify(in_slots, out_slots, changes, missing):
    q = {"text": "-", "today": "2026-12-03", "phase": "guiding", "asked": None, "step": "search",
         "goal": {"package": "com.korail.talk", "version": None, "task": "book_ticket", "slots": in_slots}}
    a = {"kind": "modify", "status": "clarify", "changes": changes, "missing": missing,
         "clarify": {"about": missing[0], "question": "-"}, "confirm": None, "out_of_scope": None, "notices": [],
         "unresolved": [],
         "goal": {"package": "com.korail.talk", "version": None, "task": "book_ticket", "slots": out_slots}}
    return check_intent(q, a)


class KeepAskedSlot(unittest.TestCase):  # S8, 준우님 PR #9 3차 리뷰 1
    base = {"departure": "서울", "arrival": "대전", "date": "2026-12-05", "passengers": 2}

    def test_keep_and_empty_changes_ok(self):
        self.assertEqual(_modify_clarify(self.base, dict(self.base), [], ["date"]), [])

    def test_drop_asked_slot_rejected(self):  # 리뷰 예: date 지우고 remove 기록
        out = {k: v for k, v in self.base.items() if k != "date"}
        self.assertNotEqual(_modify_clarify(self.base, out, [rm("2026-12-05", "date")], ["date"]), [])

    def test_change_asked_slot_rejected(self):
        out = dict(self.base, date="2026-12-06")
        self.assertNotEqual(_modify_clarify(self.base, out, [st("2026-12-06", "2026-12-05", "date")], ["date"]), [])

    def test_other_slot_changes_allowed(self):  # 「3명으로 바꾸고 날짜도 바꿀래」: passengers는 바뀌고 date만 되물음
        out = dict(self.base, passengers=3)
        self.assertEqual(_modify_clarify(self.base, out, [st(3, 2)], ["date"]), [])


def _goal(slots, package="com.korail.talk"):
    return {"package": package, "version": None, "task": "book_ticket", "slots": slots}


class OptionalSlots(unittest.TestCase):  # S6 (C2 0.6.0, PLT-01 ③ · SFR-016)
    def test_empty_slots_ok(self):
        self.assertEqual(check_goal_types(_goal({}), "출력 goal"), [])

    def test_null_values_ok(self):
        self.assertEqual(check_goal_types(_goal({"date": None, "time": None, "passengers": None}), "출력 goal"), [])

    def test_bad_formats_rejected(self):
        for slots in ({"date": "12월 5일"}, {"date": "2026-02-30"}, {"time": "7시"}, {"time": "24:00"},
                      {"passengers": 0}, {"passengers": "2"}, {"passengers": True}, {"departure": ""}):
            with self.subTest(slots=slots):
                self.assertNotEqual(check_goal_types(_goal(slots), "출력 goal"), [])


def _intent(phase, asked, in_goal, status, out_goal, missing):
    q = {"text": "-", "today": "2026-12-16", "phase": phase, "asked": asked, "step": None, "goal": in_goal}
    a = {"kind": "new", "status": status, "goal": out_goal, "changes": [], "unresolved": [], "missing": missing,
         "clarify": {"about": missing[0], "question": "-"} if missing else None,
         "confirm": None if missing else "-", "out_of_scope": None, "notices": [],
         "meta": {"latency_ms": 900, "input_tokens": 1, "output_tokens": 1}}
    return q, a


class PackageNull(unittest.TestCase):  # S9 (C2 0.6.0)
    def test_clarify_package_ok(self):
        q, a = _intent("idle", None, None, "clarify", dict(_goal({}, None), task=None), ["package", "task"])
        self.assertEqual(check_package_null(q, a), [])

    def test_ready_package_null_rejected(self):
        q, a = _intent("idle", None, None, "ready", _goal({}, None), [])
        self.assertNotEqual(check_package_null(q, a), [])

    def test_clarify_other_slot_package_null_rejected(self):
        q, a = _intent("idle", None, None, "clarify", _goal({}, None), ["date"])
        self.assertNotEqual(check_package_null(q, a), [])

    def test_input_null_only_when_asked_package(self):
        q, a = _intent("clarifying", "package", dict(_goal({}, None), task=None), "ready", _goal({}), [])
        self.assertEqual(check_package_null(q, a), [])
        q, a = _intent("clarifying", "date", _goal({}, None), "ready", _goal({}), [])
        self.assertNotEqual(check_package_null(q, a), [])

    def test_out_of_scope_keeps_asked_package_goal(self):  # 우진님 리뷰 12/17
        g = dict(_goal({}, None), task=None)
        q, a = _intent("clarifying", "package", g, "out_of_scope", g, [])
        self.assertEqual(check_package_null(q, a), [])

    def test_out_of_scope_package_null_other_cases_rejected(self):
        g = dict(_goal({}, None), task=None)
        q, a = _intent("idle", None, None, "out_of_scope", g, [])
        self.assertNotEqual(check_package_null(q, a), [])
        q, a = _intent("clarifying", "package", dict(g, task="book_ticket"), "out_of_scope", g, [])
        self.assertNotEqual(check_package_null(q, a), [])


class MetaLatency(unittest.TestCase):  # S10 (C2 0.6.0)
    def test_model_within_total(self):
        self.assertEqual(check_meta({"meta": {"latency_ms": 1900, "llm_latency_ms": 1600}}), [])
        self.assertEqual(check_meta({"meta": {"latency_ms": 5}}), [])

    def test_model_over_total_rejected(self):
        self.assertNotEqual(check_meta({"meta": {"latency_ms": 1000, "llm_latency_ms": 1200}}), [])


class NewAsksAppTaskOnly(unittest.TestCase):  # S11 (C2 0.6.7 · 우진님 #30 12/22)
    def run_(self, kind, about, missing=None):
        q = {"phase": "idle", "goal": None}
        a = {"kind": kind, "status": "clarify", "goal": {"package": "com.korail.talk", "task": "book_ticket", "slots": {}},
             "changes": [], "missing": missing or [about], "clarify": {"about": about, "question": "?"}}
        return [p for p in check_intent(q, a) if p.startswith("S11")]

    def test_new_asks_app_or_task(self):
        self.assertEqual(self.run_("new", "package"), [])
        self.assertEqual(self.run_("new", "task"), [])

    def test_new_asks_slot_rejected(self):
        for slot in ("date", "passengers", "departure"):
            self.assertNotEqual(self.run_("new", slot), [])

    def test_new_missing_other_slot_rejected(self):  # 0.6.8 · 우진님 #30 12/23
        self.assertEqual(self.run_("new", "package", ["package", "task"]), [])
        self.assertNotEqual(self.run_("new", "task", ["task", "date"]), [])
        self.assertNotEqual(self.run_("new", "package", ["package", "passengers"]), [])
        self.assertEqual(self.run_("modify", "date", ["date"]), [])


class AppName(unittest.TestCase):  # S9 · S12 (C2 0.7.0 목록 밖 앱 이름)
    def g(self, **kw):
        base = {"package": None, "version": None, "task": None, "slots": {}}
        base.update(kw)
        return base

    def test_ready_with_app_name_ok(self):
        q = {"phase": "idle", "goal": None, "asked": None}
        a = {"kind": "new", "status": "ready", "goal": self.g(app_name="우리메모"), "missing": []}
        self.assertEqual(check_package_null(q, a), [])
        self.assertEqual(check_ready_target(a), [])

    def test_open_app_only_ok(self):  # 「코레일톡 열어 줘」 = package만, task null (AI PR #23)
        a = {"kind": "new", "status": "ready", "goal": self.g(package="com.korail.talk"), "missing": []}
        self.assertEqual(check_ready_target(a), [])

    def test_ready_without_app_rejected(self):
        a = {"kind": "new", "status": "ready", "goal": self.g(task="book_ticket"), "missing": []}
        self.assertNotEqual(check_ready_target(a), [])

    def test_ready_package_null_without_app_name_still_rejected(self):
        q = {"phase": "idle", "goal": None, "asked": None}
        a = {"kind": "new", "status": "ready", "goal": self.g(task="book_ticket"), "missing": []}
        self.assertNotEqual(check_package_null(q, a), [])

    def test_input_app_name_goal_any_phase_ok(self):
        q = {"phase": "guiding", "goal": self.g(app_name="우리메모"), "asked": None}
        a = {"kind": "new", "status": "out_of_scope", "goal": q["goal"], "missing": []}
        self.assertEqual(check_package_null(q, a), [])

    def test_app_name_does_not_skip_other_status(self):  # 준우님 #41: S9를 통째로 건너뛰지 않음
        g = self.g(app_name="우리메모")
        q = {"phase": "idle", "goal": None, "asked": None}
        self.assertNotEqual(check_package_null(q, {"kind": "new", "status": "clarify", "goal": g, "missing": ["task"]}), [])
        self.assertNotEqual(check_package_null(q, {"kind": "new", "status": "out_of_scope", "goal": g, "missing": []}), [])
        q = {"phase": "guiding", "goal": self.g(app_name="다른앱"), "asked": None}
        self.assertNotEqual(check_package_null(q, {"kind": "new", "status": "out_of_scope", "goal": g, "missing": []}), [])

    def test_package_and_app_name_together_rejected(self):  # 준우님 #41
        for status in ("ready", "clarify"):
            a = {"kind": "new", "status": status, "goal": self.g(package="com.korail.talk", app_name="코레일톡"), "missing": []}
            self.assertNotEqual(check_ready_target(a), [])

    def test_blank_app_name_rejected(self):  # 준우님 #41: 스키마와 같은 기준
        a = {"kind": "new", "status": "ready", "goal": self.g(app_name="  "), "missing": []}
        self.assertNotEqual(check_ready_target(a), [])

    def test_add_modify_need_task(self):  # 준우님 #41: 앱 열기만은 new에서만
        for kind in ("add", "modify"):
            a = {"kind": kind, "status": "ready", "goal": self.g(package="com.korail.talk"), "missing": []}
            self.assertNotEqual(check_ready_target(a), [])
            a["goal"]["task"] = "book_ticket"
            self.assertEqual(check_ready_target(a), [])

    def test_pick_with_app_name_rejected(self):
        q = {"goal": {"package": "com.korail.talk", "task": "book_ticket", "slots": {}, "app_name": "코레일톡"}, "candidates": [{"idx": 0}]}
        self.assertNotEqual(check_pick(q, {"action": "UNKNOWN", "meta": {"latency_ms": 1}}), [])


if __name__ == "__main__":
    unittest.main(verbosity=1)
