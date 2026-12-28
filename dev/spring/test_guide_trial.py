import json
import subprocess
import sys
import unittest

import check_guide_trial as checker


def synthetic_trial():
    deployed = {"guide": "1" * 40, "ai": "2" * 40}
    rollback = {"guide": "3" * 40, "ai": "4" * 40}
    return {
        "redacted": True,
        "versions": {
            "approved": deployed.copy(),
            "running": deployed.copy(),
            "rollback_approved": rollback.copy(),
            "rollback_ready": rollback.copy(),
            "verified": {
                "guide": [deployed["guide"], rollback["guide"]],
                "ai": [deployed["ai"], rollback["ai"]],
            },
        },
        "trial": {
            "phone_observed": True,
            "same_session": True,
            "end_closed": True,
            "requests": [
                {"route": "intent", "http_status": 200, "status": "ASK", "c2_complete": True},
                {"route": "intent", "http_status": 200, "status": "OPEN_APP", "c2_complete": True},
                {"route": "next", "http_status": 200, "status": "WAIT", "c2_complete": True},
                {"route": "next", "http_status": 200, "status": "PICK_BY_USER", "c2_complete": True},
                {"route": "end", "http_status": 200, "status": "DONE", "c2_complete": True},
            ],
            "c2": [
                {"request": 1, "operation": "intent", "attempt": 1, "mode": "REAL_AI"},
                {"request": 3, "operation": "pick", "attempt": 1, "mode": "REAL_AI"},
            ],
        },
    }


class TrialEvidenceTest(unittest.TestCase):
    def assertRejected(self, evidence, reason):
        with self.assertRaises(checker.Rejected) as error:
            checker.check_trial(evidence)
        self.assertEqual(str(error.exception), reason)

    def test_live_calls_link_to_initial_requests_and_wait_poll_adds_no_call(self):
        self.assertEqual(checker.check_trial(synthetic_trial()), (0, [
            "PASS CONNECTION",
            "REAL_AI_VERIFIED",
            "INTENT REAL_AI",
            "INTENT NO_CALL",
            "NEXT REAL_AI",
            "NEXT NO_CALL",
            "END NO_CALL",
        ]))

    def test_all_mock_no_model_and_no_call_are_distinct_from_live_linkage(self):
        for mode, label in [("MOCK", "MOCK"), ("NO_MODEL", "NO_MODEL"), (None, "NO_CALL")]:
            with self.subTest(mode=mode):
                evidence = synthetic_trial()
                calls = evidence["trial"]["c2"]
                if mode is None:
                    calls.clear()
                else:
                    for call in calls:
                        call["mode"] = mode
                code, lines = checker.check_trial(evidence)
                self.assertEqual(code, 0)
                self.assertEqual(lines[:2], ["PASS CONNECTION", "REAL_AI_UNVERIFIED"])
                self.assertIn(f"NEXT {label}", lines)

    def test_real_intent_does_not_prove_real_pick(self):
        evidence = synthetic_trial()
        evidence["trial"]["c2"].pop()
        code, lines = checker.check_trial(evidence)
        self.assertEqual(code, 0)
        self.assertEqual(lines[:2], ["PASS CONNECTION", "REAL_AI_UNVERIFIED"])
        self.assertIn("INTENT REAL_AI", lines)
        self.assertNotIn("NEXT REAL_AI", lines)

    def test_both_live_and_mock_remain_visible_within_one_request(self):
        evidence = synthetic_trial()
        calls = evidence["trial"]["c2"]
        calls.append({**calls[1], "attempt": 2, "mode": "MOCK"})
        code, lines = checker.check_trial(evidence)
        self.assertEqual(code, 0)
        self.assertIn("NEXT MIXED", lines)

    def test_running_and_rollback_must_match_their_approved_pairs(self):
        for field in ("running", "rollback_ready"):
            for service in checker.SERVICES:
                with self.subTest(field=field, service=service):
                    evidence = synthetic_trial()
                    evidence["versions"][field][service] = "5" * 40
                    self.assertRejected(evidence, "REVISION_MISMATCH")

    def test_existence_must_be_evidenced_for_each_service_and_revision(self):
        for service in checker.SERVICES:
            for index in (0, 1):
                with self.subTest(service=service, index=index):
                    evidence = synthetic_trial()
                    evidence["versions"]["verified"][service].pop(index)
                    self.assertRejected(evidence, "REVISION_UNVERIFIED")

    def test_short_zero_and_wrong_type_shas_are_invalid(self):
        for value in ("a" * 7, "0" * 40, None, 123, "a" * 40 + "\n"):
            with self.subTest(value=value):
                evidence = synthetic_trial()
                evidence["versions"]["approved"]["guide"] = value
                self.assertRejected(evidence, "INVALID_INPUT")

    def test_extra_revisions_are_not_accepted_as_evidence(self):
        evidence = synthetic_trial()
        evidence["versions"]["verified"]["ai"].append("5" * 40)
        self.assertRejected(evidence, "INVALID_INPUT")

    def test_redaction_phone_session_end_and_no_call_coverage_require_attestation(self):
        evidence = synthetic_trial()
        evidence["redacted"] = False
        self.assertRejected(evidence, "EVIDENCE_INCOMPLETE")
        for fact in ("phone_observed", "same_session", "end_closed"):
            with self.subTest(fact=fact):
                evidence = synthetic_trial()
                evidence["trial"][fact] = False
                self.assertRejected(evidence, "EVIDENCE_INCOMPLETE")
        evidence = synthetic_trial()
        evidence["trial"]["requests"][-1]["c2_complete"] = False
        self.assertRejected(evidence, "EVIDENCE_INCOMPLETE")

    def test_missing_repeated_and_out_of_order_requests_do_not_pass(self):
        for indexes in ((0, 1, 4), (0, 1, 2, 3), (0, 1, 2, 3, 4, 4), (0, 2, 1, 3, 4)):
            with self.subTest(indexes=indexes):
                evidence = synthetic_trial()
                rows = evidence["trial"]["requests"]
                evidence["trial"]["requests"] = [rows[i] for i in indexes]
                self.assertRejected(evidence, "REQUEST_ORDER")

    def test_c1_http_error_and_wrong_http_types_fail(self):
        for value, reason in ((401, "HTTP_FAILURE"), (True, "INVALID_INPUT"),
                              ("200", "INVALID_INPUT"), (200.0, "INVALID_INPUT")):
            with self.subTest(value=value):
                evidence = synthetic_trial()
                evidence["trial"]["requests"][0]["http_status"] = value
                self.assertRejected(evidence, reason)

    def test_http_200_with_unresolved_intent_or_next_does_not_finish_trial(self):
        for index, status in ((1, "ASK"), (3, "WAIT")):
            with self.subTest(index=index):
                evidence = synthetic_trial()
                evidence["trial"]["requests"][index]["status"] = status
                self.assertRejected(evidence, "EVIDENCE_INCOMPLETE")

    def test_calls_with_missing_wrong_or_end_attribution_are_rejected(self):
        for row in (1, 5, 6, 0):
            with self.subTest(row=row):
                evidence = synthetic_trial()
                evidence["trial"]["c2"][1]["request"] = row
                self.assertRejected(evidence, "C2_LINK_INVALID")

    def test_attempts_must_be_linked_without_gaps_or_duplicates(self):
        evidence = synthetic_trial()
        evidence["trial"]["c2"][1]["attempt"] = 2
        self.assertRejected(evidence, "EVIDENCE_INCOMPLETE")
        evidence = synthetic_trial()
        calls = evidence["trial"]["c2"]
        calls.append(calls[1].copy())
        self.assertRejected(evidence, "C2_LINK_INVALID")

    def test_unknown_mode_wrong_index_type_and_nested_extra_keys_are_rejected(self):
        for key, value in (("mode", "UNKNOWN"), ("request", True), ("attempt", 1.0),
                           ("note", "fictional raw input")):
            with self.subTest(key=key):
                evidence = synthetic_trial()
                evidence["trial"]["c2"][0][key] = value
                self.assertRejected(evidence, "INVALID_INPUT")


class TrialCommandTest(unittest.TestCase):
    def run_checker(self, raw, *args):
        result = subprocess.run(
            [sys.executable, "-B", checker.__file__, *args],
            input=raw, capture_output=True, timeout=5,
        )
        self.assertEqual(result.stderr, b"")
        return result

    def test_cli_accepts_only_fixed_output_without_shas(self):
        expected_code, expected_lines = checker.check_trial(synthetic_trial())
        result = self.run_checker(json.dumps(synthetic_trial()).encode())
        self.assertEqual(result.returncode, expected_code)
        self.assertEqual(result.stdout.decode().splitlines(), expected_lines)
        self.assertNotIn(b"1" * 40, result.stdout)

    def test_cli_malformed_duplicate_invalid_utf8_and_large_input_never_echo(self):
        valid = json.dumps(synthetic_trial()).encode()
        for raw in (
            b'{"fictional-note": "for example"',
            valid.replace(b'"redacted": true', b'"redacted": false, "redacted": true'),
            b"\xff",
            b" " * (checker.MAX_INPUT_BYTES + 1),
            b"[" * 2000 + b"]" * 2000,
        ):
            with self.subTest(size=len(raw)):
                result = self.run_checker(raw)
                self.assertEqual(result.returncode, 2)
                self.assertIn(result.stdout, (b"FAIL INVALID_INPUT\n", b"FAIL INVALID_INPUT\r\n"))

    def test_cli_extra_field_and_argument_never_echo(self):
        evidence = synthetic_trial()
        evidence["trial"]["requests"][0]["raw"] = "fictional raw input"
        for raw, args in ((json.dumps(evidence).encode(), ()), (b"", ("fictional-argument",))):
            result = self.run_checker(raw, *args)
            self.assertEqual(result.returncode, 2)
            self.assertIn(result.stdout, (b"FAIL INVALID_INPUT\n", b"FAIL INVALID_INPUT\r\n"))


if __name__ == "__main__":
    unittest.main()
