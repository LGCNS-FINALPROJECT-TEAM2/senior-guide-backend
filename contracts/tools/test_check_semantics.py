"""check_semantics S5(규칙 14) 단위 시험. 쓰는 법: python contracts/tools/test_check_semantics.py
PR #9 준우님 2차 리뷰(fd870bc 기준)의 확인 사례를 그대로 넣었어요."""
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).parent))
from check_semantics import check_changes, check_intent  # noqa: E402


def add(v, slot="recipient"): return {"slot": slot, "op": "add", "value": v}
def rm(b, slot="recipient"): return {"slot": slot, "op": "remove", "before": b}
def st(v, b, slot="passengers"): return {"slot": slot, "op": "set", "value": v, "before": b}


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

    def test_list_to_scalar_rejected(self):
        self.bad({"recipient": ["손녀"]}, {"recipient": "손녀"}, [])


class ScalarSlot(unittest.TestCase):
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


if __name__ == "__main__":
    unittest.main(verbosity=1)
