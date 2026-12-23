"""안내 중 바꾸기 「네」(ok38) · 「아니요」(ok39) 예시 비교 (석주님 #41 · APP-08-02).

쓰는 법: python contracts/tools/test_intent_change.py
「아니요」는 바꾸기 전 목표, 「네」는 도착역만 바뀐 목표여야 하고 날짜 · 출발역 · 인원은 그대로여야 해요.
실제 서버가 이렇게 답하는지는 안내 서버 시험(GuideApiTest)이 봐요."""
import json
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).parent))
from check_semantics import check_changes  # noqa: E402

KORAIL = pathlib.Path(__file__).resolve().parents[1] / "examples" / "korail"


def goal(name):
    return json.loads((KORAIL / f"{name}.response.json").read_text(encoding="utf-8"))["goal"]


class ChangeYesNo(unittest.TestCase):
    def test_only_arrival_changes(self):
        yes, no = goal("ok38-intent-change-yes"), goal("ok39-intent-change-no")
        self.assertEqual((yes["package"], yes["task"]), (no["package"], no["task"]))
        self.assertEqual(check_changes(no["slots"], yes["slots"],
                                       [{"slot": "arrival", "op": "set", "value": "부산", "before": "대전"}]), [])
        for slot in ("departure", "date", "passengers"):
            self.assertIn(slot, no["slots"])
            self.assertEqual(yes["slots"][slot], no["slots"][slot])


if __name__ == "__main__":
    unittest.main(verbosity=1)
