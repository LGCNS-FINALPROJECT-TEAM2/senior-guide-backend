"""check_ai_delay.judge가 틀린 결과를 잡는지 본다. 실행: python3 -B dev/spring/test_check_ai_delay.py"""

import copy
import unittest

from check_ai_delay import judge


def step(order, status, at, took, **more):
    return {"order": order, "status": status, "answeredAtSec": at, "tookSec": took, "hasTarget": status == "GUIDE",
            "reason": {"WAIT": "AI_TIMEOUT", "PICK_BY_USER": "AI_RETRY_EXHAUSTED"}.get(status),
            "retryAfterMs": 3000 if status == "WAIT" else None, **more}


FAST = [step(1, "GUIDE", 2.1, 2.1)]
LATE = [step(1, "WAIT", 8.1, 8.1), step(2, "GUIDE", 11.2, 0.1)]
NEVER = [step(1, "WAIT", 8.1, 8.1), step(2, "PICK_BY_USER", 15.1, 4.0)]


class JudgeTest(unittest.TestCase):
    def test_expected_results_pass(self):
        for delay, steps in ((2, FAST), (10, LATE), (20, NEVER)):
            self.assertEqual([], judge(delay, steps, 1))

    def changed(self, i, **values):
        steps = copy.deepcopy(NEVER)
        steps[i].update(values)
        return judge(20, steps, 1)

    def test_wrong_results_fail(self):
        self.assertTrue(judge(20, NEVER, 2))
        self.assertTrue(judge(20, LATE, 1))
        self.assertTrue(judge(20, [], 0))
        self.assertTrue(self.changed(0, answeredAtSec=9.5))
        self.assertTrue(self.changed(0, answeredAtSec=6.0))
        self.assertTrue(self.changed(0, retryAfterMs=None))
        self.assertTrue(self.changed(1, answeredAtSec=16.5))
        self.assertTrue(self.changed(1, hasTarget=True))
        self.assertTrue(self.changed(1, reason="AI_UNSURE"))
        self.assertTrue(self.changed(0, tookSec=10.0))
        self.assertTrue(judge(2, [step(1, "GUIDE", 5.0, 5.0)], 1))


if __name__ == "__main__":
    unittest.main()
