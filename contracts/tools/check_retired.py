"""없앤 문구가 계약에 다시 나왔는지 검사.

사용: python check_retired.py <contracts 폴더>
      python check_retired.py --selftest
목록은 contracts/retired-phrases.yaml. 규칙을 바꿀 때 옛 문장을 거기 더하면,
사람이 다른 곳을 고치는 걸 잊어도 PR 검사에서 걸려요(12/22 429 엇갈림 뒤 추가).
"""
import pathlib
import re
import sys
import yaml

SKIP = {"CHANGELOG.md", "retired-phrases.yaml"}
SUFFIX = {".yaml", ".yml", ".json", ".md"}


def load_rules(root):
    doc = yaml.safe_load((root / "retired-phrases.yaml").read_text(encoding="utf-8"))
    return [(re.compile(p["pattern"]), p) for p in doc["phrases"]]


QUOTED = re.compile(r"「[^」]*」")


def scan_text(name, text, rules):
    found = []
    for no, line in enumerate(text.splitlines(), 1):
        live = QUOTED.sub("「」", line)  # 낫표 안 = 옛 규칙 설명이라 뺌
        for pat, p in rules:
            if pat.search(live):
                found.append(f"{name}:{no}: 없앤 문구 /{p['pattern']}/ ({p['since']}) → 지금 규칙: {p['now']}")
    return found


def main(root):
    root = pathlib.Path(root)
    rules = load_rules(root)
    errs = []
    files = 0
    for f in sorted(root.rglob("*")):
        if not f.is_file() or f.suffix not in SUFFIX or f.name in SKIP:
            continue
        if f.name.startswith("bad"):  # 틀린 예시는 옛 규칙을 일부러 담아서 안 봄
            continue
        if any(part in ("node_modules", "__pycache__") for part in f.parts):
            continue
        files += 1
        errs += scan_text(str(f.relative_to(root)), f.read_text(encoding="utf-8"), rules)
    for e in errs:
        print(e)
    print(f"없앤 문구 검사: 문구 {len(rules)}개 · 파일 {files}개 · 걸림 {len(errs)}개")
    return 1 if errs else 0


def selftest():
    root = pathlib.Path(__file__).resolve().parent.parent
    rules = load_rules(root)
    bad = [
        "출입증 없이 열린 주소라 정문 IP별 요청 한도(R18) → 429",
        "정문 429는 본문 · Retry-After가 없을 수 있음",
        "동의가 꺼져 있거나 서버가 읽지 못하면 STOP",
        "끄면(또는 서버가 동의 상태를 읽지 못하면) 안내하지 않아요",
        "동의가 없어도 국내 분류 모델로 이어 감",
        "NO_AI_CONSENT(외부 AI 동의가 꺼짐 · 서버가 읽지 못함)면 say를 읽고",
        "꺼져 있거나 서버가 읽지 못하면 STOP. 0.9.0의 「국내 분류」는 없앰",
    ]
    ok = [
        "IP별 요청 한도(서비스 안 필터, V-67, 0.17.2: 정문은 429를 내지 않음)",
        "0.9.0 ~ 0.16.3의 「동의가 없어도 국내 분류 모델로 이어 감」은 없앰",
        "서버가 동의를 읽지 못하면 STOP이 아니라 503 SERVER_BUSY",
    ]
    fails = [s for s in bad if not scan_text("t", s, rules)] + [s for s in ok if scan_text("t", s, rules)]
    for s in fails:
        print("자체 시험 틀림:", s)
    print(f"없앤 문구 자체 시험: {len(bad) + len(ok) - len(fails)}/{len(bad) + len(ok)}")
    return 1 if fails else 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        sys.exit(selftest())
    sys.exit(main(sys.argv[1]))
