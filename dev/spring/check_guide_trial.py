"""Check redacted 5.3.1.5 trial evidence locally.

Run python3 -B dev/spring/check_guide_trial.py < redacted-trial.json.
See test_guide_trial.synthetic_trial() for a complete fictional input.

Supply only a redacted evidence summary. Correlation uses local row numbers.
Use full Git commit hashes. In versions.verified, attest the commits
independently checked for the running and available rollback builds, by service.
Set phone_observed, same_session and end_closed after checking the phone and
confirming that the final end request newly closed that session.
List requests chronologically. A c2 entry's request is the 1-based row of the
initiating request, linked before redaction. Include all attempts. Set each row's
c2_complete only with evidence of coverage, including when there were no calls.
Use REAL_AI for a matched model invocation, MOCK for a matched mock response,
and NO_MODEL for a matched AI service call with confirmed no model invocation.
WAIT polls and local confirmations can have no new calls.

This offline checker verifies the consistency of the supplied evidence.
Scope: the first intent(s), next request(s) and end, not the full journey.
Exit 0 reports a consistent connection trial. The separate mode result
distinguishes live intent and pick from mock or no-call evidence.
Exit 2 means invalid, incomplete or unsuccessful trial evidence.
This is not a verdict on AI accuracy, screen guidance or WBS approval.
"""

import json
import re
import sys


MAX_INPUT_BYTES = 64 * 1024
SHA = re.compile(r"[0-9a-f]{40}")
SERVICES = ("guide", "ai")
ROUTES = ("intent", "next", "end")
C2_OPERATIONS = {"intent": "intent", "next": "pick"}
MODES = {"REAL_AI", "MOCK", "NO_MODEL"}
INTENT_READY = {"OPEN_APP", "GUIDE"}
NEXT_READY = {"GUIDE", "PICK_BY_USER", "CONFIRM", "DONE"}
STATUSES = {
    "intent": INTENT_READY | {"ASK", "WAIT", "STOP", "DONE"},
    "next": NEXT_READY | {"ASK", "WAIT", "STOP", "NEED_IMAGE"},
    "end": {"DONE"},
}


class Rejected(ValueError):
    """A rejection with a fixed output code."""


def fields(value, *keys):
    if type(value) is not dict or value.keys() != set(keys):
        raise Rejected("INVALID_INPUT")


def attest(value):
    if type(value) is not bool:
        raise Rejected("INVALID_INPUT")
    if not value:
        raise Rejected("EVIDENCE_INCOMPLETE")


def is_sha(value):
    return type(value) is str and SHA.fullmatch(value) is not None and value != "0" * 40


def check_versions(versions):
    pairs = ("approved", "running", "rollback_approved", "rollback_ready")
    fields(versions, *pairs, "verified")
    for name in pairs:
        fields(versions[name], *SERVICES)
        if not all(is_sha(value) for value in versions[name].values()):
            raise Rejected("INVALID_INPUT")

    verified = versions["verified"]
    fields(verified, *SERVICES)
    for service in SERVICES:
        shas = verified[service]
        if type(shas) is not list or not all(is_sha(sha) for sha in shas):
            raise Rejected("INVALID_INPUT")
        if len(shas) != len(set(shas)):
            raise Rejected("INVALID_INPUT")

    if versions["approved"] != versions["running"]:
        raise Rejected("REVISION_MISMATCH")
    if versions["rollback_approved"] != versions["rollback_ready"]:
        raise Rejected("REVISION_MISMATCH")

    for service in SERVICES:
        required = {versions["running"][service], versions["rollback_ready"][service]}
        shas = set(verified[service])
        if not required.issubset(shas):
            raise Rejected("REVISION_UNVERIFIED")
        if shas != required:
            raise Rejected("INVALID_INPUT")


def check_requests(requests):
    if type(requests) is not list:
        raise Rejected("INVALID_INPUT")
    for row in requests:
        fields(row, "route", "http_status", "status", "c2_complete")
        route, status = row["route"], row["status"]
        if type(route) is not str or route not in STATUSES or type(status) is not str:
            raise Rejected("INVALID_INPUT")
        if status not in STATUSES[route] or type(row["http_status"]) is not int:
            raise Rejected("INVALID_INPUT")
        if not 100 <= row["http_status"] <= 599:
            raise Rejected("INVALID_INPUT")
        if row["http_status"] != 200:
            raise Rejected("HTTP_FAILURE")
        attest(row["c2_complete"])

    routes = [row["route"] for row in requests]
    if set(routes) != set(ROUTES) or routes.count("end") != 1 or routes != sorted(routes, key=ROUTES.index):
        raise Rejected("REQUEST_ORDER")
    first_next = routes.index("next")
    if requests[first_next - 1]["status"] not in INTENT_READY:
        raise Rejected("EVIDENCE_INCOMPLETE")
    if requests[-2]["status"] not in NEXT_READY:
        raise Rejected("EVIDENCE_INCOMPLETE")


def calls_by_request(requests, calls):
    if type(calls) is not list:
        raise Rejected("INVALID_INPUT")
    by_request = [{} for _ in requests]
    for call in calls:
        fields(call, "request", "operation", "attempt", "mode")
        request, attempt = call["request"], call["attempt"]
        operation, mode = call["operation"], call["mode"]
        if type(request) is not int or type(attempt) is not int:
            raise Rejected("INVALID_INPUT")
        if type(operation) is not str or operation not in C2_OPERATIONS.values():
            raise Rejected("INVALID_INPUT")
        if type(mode) is not str or mode not in MODES:
            raise Rejected("INVALID_INPUT")
        if not 1 <= request <= len(requests) or attempt not in (1, 2):
            raise Rejected("C2_LINK_INVALID")
        if C2_OPERATIONS.get(requests[request - 1]["route"]) != operation:
            raise Rejected("C2_LINK_INVALID")
        attempts = by_request[request - 1]
        if attempt in attempts:
            raise Rejected("C2_LINK_INVALID")
        attempts[attempt] = mode
    if any(2 in attempts and 1 not in attempts for attempts in by_request):
        raise Rejected("EVIDENCE_INCOMPLETE")
    return [set(attempts.values()) for attempts in by_request]


def check_trial(document):
    fields(document, "redacted", "versions", "trial")
    attest(document["redacted"])
    check_versions(document["versions"])
    trial = document["trial"]
    fields(trial, "phone_observed", "same_session", "end_closed", "requests", "c2")
    for fact in ("phone_observed", "same_session", "end_closed"):
        attest(trial[fact])

    requests = trial["requests"]
    check_requests(requests)
    modes_by_request = calls_by_request(requests, trial["c2"])
    real_routes = set()
    mock_seen = False
    lines = []
    for row, modes in zip(requests, modes_by_request):
        route = row["route"]
        if "REAL_AI" in modes:
            real_routes.add(route)
        mock_seen |= "MOCK" in modes
        classification = "MIXED" if len(modes) > 1 else next(iter(modes), "NO_CALL")
        lines.append(f"{route.upper()} {classification}")

    live = real_routes == C2_OPERATIONS.keys() and not mock_seen
    mode = "REAL_AI_VERIFIED" if live else "REAL_AI_UNVERIFIED"
    return 0, ["PASS CONNECTION", mode, *lines]


def unique_object(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise Rejected("INVALID_INPUT")
    return result


def main():
    try:
        if len(sys.argv) != 1:
            raise Rejected("INVALID_INPUT")
        raw = sys.stdin.buffer.read(MAX_INPUT_BYTES + 1)
        if len(raw) > MAX_INPUT_BYTES:
            raise Rejected("INVALID_INPUT")
        document = json.loads(raw.decode("utf-8"), object_pairs_hook=unique_object)
        code, lines = check_trial(document)
    except Rejected as error:
        code, lines = 2, [f"FAIL {error}"]
    except (ValueError, OSError, RecursionError):
        code, lines = 2, ["FAIL INVALID_INPUT"]
    print("\n".join(lines))
    return code


if __name__ == "__main__":
    raise SystemExit(main())
