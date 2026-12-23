"""C1 · C2 · C3 공통 규칙과 C1 · C3 응답의 추적 헤더를 검사.

사용: python check_common.py <contracts 폴더>
같지 않으면 다른 곳을 적고 1로 끝나요(CI 실패).
"""
import sys
import pathlib
import yaml


def load(p):
    return yaml.safe_load(p.read_text(encoding="utf-8"))


def check_trace_headers(doc, errs, contract="C3"):
    # 공통 응답은 한 번만 검사한다. 본문이 없는 304도 추적 번호가 필요하다.
    # (C1 0.16.1 · 우진님 #30 리뷰) C1도 같은 규칙: health 200 · 503 · 426을 포함한 모든 응답
    common = doc["components"].get("responses", {})
    shared = {f"#/components/responses/{name}" for name in common}

    def check(label, response):
        header = response.get("headers", {}).get("X-Trace-Id", {})
        if header.get("$ref") != "#/components/headers/TraceId":
            errs.append(f"{contract} {label} 응답에 X-Trace-Id의 TraceId 참조가 없음")

    for name, response in common.items():
        check(name, response)
    for path, ops in doc["paths"].items():
        for method, op in ops.items():
            if not isinstance(op, dict):
                continue
            for code, response in op.get("responses", {}).items():
                if response.get("$ref") not in shared:
                    check(f"{method.upper()} {path} {code}", response)


def main(root):
    root = pathlib.Path(root)
    c4 = load(root / "c4-common.yaml")
    c1 = load(root / "c1-app-server.openapi.yaml")
    c2 = load(root / "c2-server-ai.openapi.yaml")
    s1 = c1["components"]["schemas"]
    s2 = c2["components"]["schemas"]
    errs = []
    check_trace_headers(c1, errs, "C1")

    def same(name, got, want):
        if list(got) != list(want):
            errs.append(f"{name}: C4 {list(want)} / 계약 {list(got)}")

    same("C1 Status", s1["Status"]["enum"], c4["status"])
    same("C1 Reason", s1["Reason"]["enum"], c4["reason"])
    same("C1 오류 코드",
         s1["ErrorResponse"]["properties"]["error"]["properties"]["code"]["enum"],
         [e["code"] for e in c4["c1_errors"]])
    same("C2 오류 코드",
         s2["ErrorOutput"]["properties"]["error"]["properties"]["code"]["enum"],
         [e["code"] for e in c4["c2_errors"]])

    # C1 짚기 방식 tapPolicy = C4 sensitive.tap_policy 키(대문자). stop은 STOP + RISK_SCREEN이라 빠짐 (C1 0.7.0)
    tp = s1.get("NextResponse", {}).get("properties", {}).get("tapPolicy")
    if tp is not None:
        want = [k.upper() for k in c4["sensitive"]["tap_policy"] if k != "stop"]
        same("C1 tapPolicy", tp["enum"], want)
        stop = c4["sensitive"]["risk_screen_response"]
        if stop["c1_status"] not in c4["status"] or stop["c1_reason"] not in c4["reason"]:
            errs.append(f"C4 risk_screen_response {stop} 가 status · reason에 없음")

    # C3 오류 코드: C1 표 + c3_errors 안에 있어야 함
    c3p = root / "c3-maps.openapi.yaml"
    if c3p.exists():
        c3 = load(c3p)
        check_trace_headers(c3, errs)
        allowed = [e["code"] for e in c4["c1_errors"]] + [e["code"] for e in c4.get("c3_errors", [])]
        for code in c3["components"]["schemas"]["ErrorResponse"]["properties"]["error"]["properties"]["code"]["enum"]:
            if code not in allowed:
                errs.append(f"C3 오류 코드 {code}가 C4에 없음")

    # C1 HTTP 상태: 계약에 쓰인 4xx · 5xx가 C4 표에 있는지
    c4_http = {e["http"] for e in c4["c1_errors"]}
    for path, ops in c1["paths"].items():
        for method, op in ops.items():
            if not isinstance(op, dict):
                continue
            for code in op.get("responses", {}):
                if str(code)[0] in "45" and int(code) not in c4_http:
                    errs.append(f"C1 {method.upper()} {path}: HTTP {code}가 C4 c1_errors에 없음")

    # C2 오류가 C1에 내보내는 status · reason이 C1에 있는 값인지
    for e in c4["c2_errors"]:
        for k in ("c1_status", "c1_status_next", "c1_status_intent"):
            if k in e and e[k] not in c4["status"]:
                errs.append(f"C4 c2_errors {e['code']}.{k} = {e[k]} 가 status에 없음")
        if e["c1_reason"] not in c4["reason"]:
            errs.append(f"C4 c2_errors {e['code']}.c1_reason = {e['c1_reason']} 가 reason에 없음")

    # C2 0.6.0부터 C4 호출 기록과 두 시간 필드의 이름이 같아야 한다.
    meta = s2["Meta"]["properties"]
    if "llm_latency_ms" in meta or "c2_call_log" in c4:
        log = c4.get("c2_call_log", {})
        for key in ("latency_ms", "llm_latency_ms"):
            if key not in meta or key not in log.get("fields", []) or key not in log:
                errs.append(f"C2 Meta와 C4 c2_call_log의 시간 필드 불일치: {key}")

    # C2 헤더 이름 · X-Timeout-Ms 상한
    params = {v["name"]: v for v in c2["components"].get("parameters", {}).values()}
    for h, spec in c4["headers"].items():
        if "C2 요청" in spec["where"] and h not in params:
            errs.append(f"C2에 헤더 {h} 없음")
    tm = params.get("X-Timeout-Ms", {}).get("schema", {}).get("maximum")
    if tm != c4["timeouts_ms"]["ai_call_max"]["value"]:
        errs.append(f"X-Timeout-Ms 상한: C4 {c4['timeouts_ms']['ai_call_max']['value']} / C2 {tm}")

    if errs:
        print("공통 규칙과 다른 곳", len(errs), "개")
        for e in errs:
            print(" -", e)
        return 1
    print("공통 규칙 검사 통과 (상태 · 이유 · 오류 코드 · HTTP · 짚기 방식 · 헤더 · 시간 상한)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "."))
