"""합성 JSON만 사용하는 5.4.1.2 오프라인 대조 시험."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from check_release_images import check


def sample():
    rows = []
    for service in ("guide", "ai", "ops", "account"):
        image = {"kind": "image_id", "digest": "sha256:" + "a" * 64, "commit": "b" * 40}
        if service == "ai":
            image.update(kind="manifest_digest", platform="linux/arm64")
        rows.append({
            "service": service, "approval_verified": True, "running": True,
            "approved": dict(image, source="build_record"),
            "runtime": dict(image, source="runtime_inspect"),
        })
    return {"services": rows}


MATCHED = {"guide": "MATCH", "ai": "MATCH", "ops": "MATCH", "account": "MATCH"}
UNVERIFIED = dict.fromkeys(MATCHED, "UNKNOWN")


class ReleaseImagesTest(unittest.TestCase):
    def setUp(self):
        self.data = sample()
        self.rows = self.data["services"]

    def test_all_four_and_both_identifier_kinds(self):
        self.rows.reverse()
        self.assertEqual(check(self.data), MATCHED)

    def test_digest_or_commit_mismatch(self):
        for field, value in (("digest", "sha256:" + "c" * 64), ("commit", "d" * 40)):
            with self.subTest(field=field):
                self.rows[1]["runtime"][field] = value
                self.assertEqual(check(self.data), dict(MATCHED, ai="MISMATCH"))

    def test_mismatch_requires_comparable_records(self):
        self.rows[0]["runtime"]["commit"] = "c" * 40
        self.rows[0]["approval_verified"] = False
        self.assertEqual(check(self.data), dict(MATCHED, guide="UNKNOWN"))

    def test_short_or_malformed_values_on_either_side(self):
        for side in ("approved", "runtime"):
            for field, values in (
                ("digest", ("latest", "guide:stable", "a" * 64, "sha256:" + "0" * 64,
                            "sha256:" + "a" * 63, "sha256:" + "a" * 65, "sha256:" + "g" * 64)),
                ("commit", ("b" * 7, "b" * 39, "b" * 41, "0" * 40, "g" * 40, "b" * 40 + "\n")),
            ):
                for value in values:
                    with self.subTest(side=side, field=field, length=len(value)):
                        data = sample()
                        data["services"][0][side][field] = value
                        self.assertEqual(check(data), dict(MATCHED, guide="UNKNOWN"))

    def test_missing_or_wrong_source(self):
        for side in ("approved", "runtime"):
            for value in (None, "", "tag", "unverified"):
                with self.subTest(side=side, value=value):
                    data = sample()
                    image = data["services"][2][side]
                    if value is None:
                        del image["source"]
                    else:
                        image["source"] = value
                    self.assertEqual(check(data), dict(MATCHED, ops="UNKNOWN"))

    def test_swapped_sources_are_unknown(self):
        self.rows[2]["approved"]["source"] = "runtime_inspect"
        self.rows[2]["runtime"]["source"] = "build_record"
        self.assertEqual(check(self.data), dict(MATCHED, ops="UNKNOWN"))

    def test_missing_or_unverified_approval_and_stopped_runtime(self):
        for field in ("approval_verified", "running"):
            for value in (None, False, 1, "true"):
                with self.subTest(field=field, value=value):
                    data = sample()
                    row = data["services"][3]
                    if value is None:
                        del row[field]
                    else:
                        row[field] = value
                    self.assertEqual(check(data), dict(MATCHED, account="UNKNOWN"))

    def test_missing_service_and_duplicate_even_if_identical(self):
        self.rows.append(self.rows[0].copy())
        self.rows.pop(2)
        self.assertEqual(check(self.data), dict(MATCHED, guide="UNKNOWN", ops="UNKNOWN"))

    def test_missing_image_or_required_field(self):
        for side in ("approved", "runtime"):
            for key in ("kind", "commit", "digest", "platform"):
                with self.subTest(side=side, key=key):
                    data = sample()
                    del data["services"][1][side][key]
                    self.assertEqual(check(data), dict(MATCHED, ai="UNKNOWN"))
            data = sample()
            del data["services"][0][side]
            self.assertEqual(check(data), dict(MATCHED, guide="UNKNOWN"))

    def test_different_identifier_kind_even_with_equal_digest(self):
        self.rows[0]["runtime"].update(kind="manifest_digest", platform="linux/amd64")
        self.assertEqual(check(self.data), dict(MATCHED, guide="UNKNOWN"))

    def test_platform_mismatch_or_index_is_unknown(self):
        for platform in ("linux/amd64", "linux/arm64/v8", "multi", None):
            with self.subTest(platform=platform):
                self.rows[1]["runtime"]["platform"] = platform
                self.assertEqual(check(self.data), dict(MATCHED, ai="UNKNOWN"))
        self.rows[1]["approved"]["kind"] = self.rows[1]["runtime"]["kind"] = "index_digest"
        self.assertEqual(check(self.data), dict(MATCHED, ai="UNKNOWN"))

    def test_forbidden_fields_reject_whole_document(self):
        for level in ("root", "row", "approved", "runtime"):
            with self.subTest(level=level):
                data = sample()
                row = data["services"][0]
                target = {"root": data, "row": row, "approved": row["approved"],
                          "runtime": row["runtime"]}[level]
                target["authorization"] = "SYNTHETIC_PRIVATE"
                self.assertEqual(check(data), UNVERIFIED)

    def test_unknown_service_and_malformed_document(self):
        self.rows[0]["service"] = "SYNTHETIC_PRIVATE"
        for data in (self.data, [], None, {}, {"services": {}}, {"services": [False]}):
            self.assertEqual(check(data), UNVERIFIED)

    def run_cli(self, data, code, expected):
        directory = Path(__file__).resolve().parent
        with tempfile.TemporaryDirectory(dir=directory) as folder:
            path = Path(folder) / "SYNTHETIC_PRIVATE.json"
            if data is not None:
                path.write_bytes(data if isinstance(data, bytes) else json.dumps(data).encode())
            result = subprocess.run(
                [sys.executable, "-B", str(directory / "check_release_images.py"), str(path)],
                capture_output=True, timeout=10,
            )
        self.assertEqual(result.returncode, code)
        self.assertEqual(result.stderr, b"")
        self.assertEqual(result.stdout.splitlines(),
                         [f"{name} {state}".encode() for name, state in expected.items()])

    def test_cli_match_mismatch_and_unknown(self):
        self.run_cli(self.data, 0, MATCHED)
        self.rows[0]["running"] = False
        self.run_cli(self.data, 2, dict(MATCHED, guide="UNKNOWN"))
        self.rows[1]["approved"]["commit"] = "d" * 40
        self.run_cli(self.data, 1, dict(MATCHED, guide="UNKNOWN", ai="MISMATCH"))

    def test_cli_never_echoes_data_or_paths_on_error(self):
        self.rows[3]["runtime"]["password"] = "SYNTHETIC_PRIVATE"
        for data in (None, self.data, b"\xffSYNTHETIC_PRIVATE", b'{"SYNTHETIC_PRIVATE":',
                     b'{"services":[],"services":[]}', b" " * 65537):
            with self.subTest(case=type(data).__name__):
                self.run_cli(data, 2, UNVERIFIED)

    def test_cli_duplicate_nested_key_is_not_silently_overwritten(self):
        raw = json.dumps(self.data).replace('"running": true', '"running": false, "running": true', 1)
        self.run_cli(raw.encode(), 2, UNVERIFIED)


if __name__ == "__main__":
    unittest.main()
