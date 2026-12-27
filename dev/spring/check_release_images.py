"""5.4.1.2 승인 빌드와 실행본의 비식별 JSON 요약을 오프라인에서 비교한다.

입력은 test_release_images.sample() 형태의 로컬 JSON 한 파일이다.
source는 승인 빌드 기록(build_record)과 실행 중인 컨테이너 관측(runtime_inspect)
구분값이다. 승인 확인과 출처는 입력자가 검증한 사실을 표시한다.
manifest_digest에는 단일 플랫폼 매니페스트만 사용한다. 태그나 멀티 플랫폼
인덱스는 비교 대상이 아니다. 원본 식별값과 입력 경로는 출력하지 않는다.
"""
import json
import re
import stat
import sys
from pathlib import Path

SERVICES = ("guide", "ai", "ops", "account")
MAX_BYTES = 64 * 1024
FIELDS = {"service", "approval_verified", "running", "approved", "runtime"}
IMAGE_FIELDS = {"source", "kind", "digest", "commit", "platform"}
PLATFORMS = ("linux/amd64", "linux/arm64", "linux/arm64/v8", "linux/arm/v7")
UNKNOWN = "UNKNOWN"
MISMATCH = "MISMATCH"
MATCH = "MATCH"


def unique_object(pairs):
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError
        obj[key] = value
    return obj


def valid_image(image, source):
    if not isinstance(image, dict) or image.get("source") != source:
        return False
    kind = image.get("kind")
    if kind == "manifest_digest":
        if image.get("platform") not in PLATFORMS:
            return False
    elif kind != "image_id" or "platform" in image:
        return False
    digest = image.get("digest")
    commit = image.get("commit")
    return (isinstance(digest, str) and re.fullmatch(r"sha256:[0-9a-f]{64}", digest)
            and digest != "sha256:" + "0" * 64
            and isinstance(commit, str) and re.fullmatch(r"[0-9a-f]{40}", commit)
            and commit != "0" * 40)


def compare(row):
    if row.get("approval_verified") is not True or row.get("running") is not True:
        return UNKNOWN
    approved = row.get("approved")
    runtime = row.get("runtime")
    if not valid_image(approved, "build_record") or not valid_image(runtime, "runtime_inspect"):
        return UNKNOWN
    if approved["kind"] != runtime["kind"] or approved.get("platform") != runtime.get("platform"):
        return UNKNOWN
    if approved["digest"] != runtime["digest"] or approved["commit"] != runtime["commit"]:
        return MISMATCH
    return MATCH


def check(summary):
    """모호한 근거는 UNKNOWN, 비교 가능한 근거끼리 다른 경우에만 MISMATCH."""
    states = dict.fromkeys(SERVICES, UNKNOWN)
    if not isinstance(summary, dict) or summary.keys() != {"services"}:
        return states
    rows = summary["services"]
    if not isinstance(rows, list):
        return states
    grouped = {name: [] for name in SERVICES}
    for row in rows:
        if not isinstance(row, dict) or row.get("service") not in SERVICES or row.keys() - FIELDS:
            return states
        for side in ("approved", "runtime"):
            image = row.get(side)
            if isinstance(image, dict) and image.keys() - IMAGE_FIELDS:
                return states
        grouped[row["service"]].append(row)
    for name, entries in grouped.items():
        if len(entries) == 1:
            states[name] = compare(entries[0])
    return states


def read_summary(path):
    if not stat.S_ISREG(path.lstat().st_mode):
        raise ValueError
    with path.open("rb") as stream:
        data = stream.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES:
        raise ValueError
    return json.loads(data.decode("utf-8"), object_pairs_hook=unique_object)


def main(args):
    states = dict.fromkeys(SERVICES, UNKNOWN)
    if len(args) == 1:
        try:
            states = check(read_summary(Path(args[0])))
        except (OSError, ValueError, RecursionError):
            pass
    for service, state in states.items():
        print(service, state)
    if MISMATCH in states.values():
        return 1
    return 2 if UNKNOWN in states.values() else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
