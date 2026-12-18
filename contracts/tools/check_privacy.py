"""C1 요청 예시의 화면 글자가 C4 가리기 규칙을 지키는지 검사 (C1 0.8.0, 12/4).

검사하는 것 (C4 privacy):
  P1 long_text_cap: 입력 · 비밀번호 칸이 아닌 칸의 text · desc가 over_chars를 넘으면 틀림
      (단 「…(N자)」 · 「[대화 N자]」 · 「[리뷰 N자]」로 이미 줄인 글은 통과)
  P2 balance_masked: 「잔액」 바로 뒤에 금액 숫자가 오면 틀림(「잔액 [잔액]」이어야 함)
  P3 others_text_masked: 앱별 목록(desc_starts_with)에 걸리는 desc가 원문으로 오면 틀림

쓰는 법: python contracts/tools/check_privacy.py contracts/c4-common.yaml contracts/examples/korail [더 많은 폴더]
expect: schema_fail · semantic_fail 예시는 건너뜀(틀린 예시라서). expect: privacy_fail은 반대로 틀려야 통과.
"""
import json
import re
import sys
from pathlib import Path

import yaml


def rules(c4_path):
    c4 = yaml.safe_load(Path(c4_path).read_text(encoding="utf-8"))
    sens = c4["sensitive"]
    cap = sens["long_text_cap"]["over_chars"]
    starts = {
        a["package"]: a["desc_starts_with"]
        for a in sens["others_text_masked"]["by_app"]
        if "desc_starts_with" in a
    }
    return cap, starts


SHORTENED = re.compile(r"(…\(\d+자\)$)|^\[(대화|리뷰) \d+자\]$")
BALANCE = re.compile(r"잔액\s*[\d,]+\s*원")


def check_request(req, cap, starts):
    errs = []
    pkg = (req.get("app") or {}).get("package")
    for e in (req.get("screen") or {}).get("elements", []):
        if e.get("password") or e.get("editable") or e.get("role") == "INPUT":
            continue
        for key in ("text", "desc"):
            v = e.get(key)
            if not isinstance(v, str):
                continue
            if len(v) > cap and not SHORTENED.search(v):
                errs.append(f"P1 idx {e['idx']} {key} {len(v)}자 > {cap}")
            if BALANCE.search(v):
                errs.append(f"P2 idx {e['idx']} {key} 잔액 금액이 그대로")
            pre = starts.get(pkg)
            if key == "desc" and pre and v.startswith(pre):
                errs.append(f"P3 idx {e['idx']} desc가 「{pre}」로 시작(리뷰 원문)")
    return errs


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        sys.exit(2)
    cap, starts = rules(sys.argv[1])
    total = bad = 0
    for d in sys.argv[2:]:
        man = json.loads(Path(d, "manifest.json").read_text(encoding="utf-8"))
        for m in man:
            if m.get("kind") != "request" or m.get("operationId") != "guideNext":
                continue
            exp = m.get("expect")
            if exp in ("schema_fail", "semantic_fail"):
                continue
            total += 1
            req = json.loads(Path(d, m["file"]).read_text(encoding="utf-8"))
            errs = check_request(req, cap, starts)
            if exp == "privacy_fail":
                if not errs:
                    bad += 1
                    print(f"✗ {d}/{m['file']}: 틀려야 하는데 통과")
                continue
            if errs:
                bad += 1
                print(f"✗ {d}/{m['file']}: " + " · ".join(errs))
    print(f"가리기 검사 {total}개 중 실패 {bad}")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
