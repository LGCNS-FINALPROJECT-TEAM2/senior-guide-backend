"""C3 발행본 고르기 · 철회 재조회 예시 검사 (C3 0.7.0 「앱 버전에 맞는 발행본 고르기」 · 「철회를 알아채기」).

쓰는 법: python contracts/tools/check_map_select.py contracts/examples/map-select/cases.json
- 규칙대로 다시 고른 결과(상태 · 판 번호 · ETag)가 예시의 expect와 같은지 봐요. 서버 구현(1월)도 같은 예시로 시험해요
- 버전은 숫자 자리끼리 비교하고 양 끝을 포함해요. 예시에는 숫자 버전만 써요(글자가 섞인 버전은 운영 서버 시험이 맡음)
"""
import json
import pathlib
import sys


def ver(text):
    parts = tuple(int(p) for p in text.split("."))
    return parts + (0,) * (8 - len(parts))


def usable(releases):
    """철회한 판과 상한(to)이 없는 옛 판은 목록에서도 파일에서도 뺌(우진님 12/24)"""
    return [r for r in releases if not r["revoked"] and r["to"] is not None]


def choose(releases, app_version):
    """쓸 수 있는 판 중 앱 버전이 범위에 드는 가장 큰 판. 없으면 None"""
    v = ver(app_version)
    fit = [r for r in usable(releases) if ver(r["from"]) <= v <= ver(r["to"])]
    return max(fit, key=lambda r: r["map_version"], default=None)


def respond(package, releases, app_version, if_none_match):
    live = [r["map_version"] for r in usable(releases)]
    out = {"indexVersion": max(live, default=None), "status": 404, "map_version": None, "etag": None}
    r = choose(releases, app_version)  # 304도 다시 고른 뒤에만
    if r:
        etag = f'"{package}-v{r["map_version"]}-{app_version}"'
        out.update(status=304 if etag == if_none_match else 200, map_version=r["map_version"], etag=etag)
    return out


def main(path):
    doc = json.loads(pathlib.Path(path).read_text(encoding="utf-8"))
    bad = 0
    for c in doc["cases"]:
        got = respond(doc["package"], c["releases"], c["appVersion"], c["ifNoneMatch"])
        ok = got == c["expect"]
        bad += not ok
        print("ok  " if ok else "FAIL", c["name"], "" if ok else f"→ {got}")
    print(f"\n발행본 고르기 {len(doc['cases'])}개 중 실패 {bad}")
    return 1 if bad or not doc["cases"] else 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    sys.exit(main(sys.argv[1]))
