"""계약 예시 검사: examples/<시나리오>/manifest.json에 적힌 예시 JSON이 계약 파일 모양과 맞는지 확인.

쓰는 법: python contracts/tools/check_examples.py contracts/c1-app-server.openapi.yaml contracts/examples/korail
- 계약은 「모르는 칸은 무시」라 additionalProperties를 열어 두지만, 예시는 오타를 잡으려고 **엄격 모드**로 검사해요
  (속성이 정해진 객체에 additionalProperties: false를 붙여서)
- manifest에 `"expect": "schema_fail"`이면 **일부러 틀린 예시** — 검사가 잡아야 통과(못 잡으면 FAIL)
  (`"expect": "semantic_fail"`은 모양은 맞고 뜻이 틀린 예시 — 여기선 모양이 맞아야 통과, 뜻은 check_semantics.py)
- 필요: pip install pyyaml jsonschema
"""
import copy
import json
import pathlib
import sys

import yaml
from jsonschema import Draft202012Validator

METHODS = ("get", "post", "put", "patch", "delete")


def strict(node):
    """속성이 정해진 객체 스키마에 additionalProperties: false를 붙임 (예시 오타 잡기용)."""
    if isinstance(node, dict):
        t = node.get("type")
        # (옛 PR #17) type: [object, null]인 칸도 닫음
        is_obj = t == "object" or (isinstance(t, list) and "object" in t)
        if is_obj and "properties" in node and "additionalProperties" not in node:
            node["additionalProperties"] = False
        for v in node.values():
            strict(v)
    elif isinstance(node, list):
        for v in node:
            strict(v)
    return node


def resolve(doc, obj):
    while isinstance(obj, dict) and "$ref" in obj and obj["$ref"].startswith("#/"):
        cur = doc
        for part in obj["$ref"][2:].split("/"):
            cur = cur[part]
        obj = cur
    return obj


def find_op(doc, op_id):
    for path, item in doc["paths"].items():
        for m in METHODS:
            if m in item and item[m].get("operationId") == op_id:
                return f"{m.upper()} {path}", item[m]
    raise KeyError(f"operationId 없음: {op_id}")


def main(contract, ex_dir):
    doc = yaml.safe_load(pathlib.Path(contract).read_text(encoding="utf-8"))
    sdoc = strict(copy.deepcopy(doc))
    ex_dir = pathlib.Path(ex_dir)
    manifest = json.loads((ex_dir / "manifest.json").read_text(encoding="utf-8"))
    if not manifest:
        print(f"FAIL {ex_dir}: manifest.json에 예시가 없음")
        return 1
    listed = {m["file"] for m in manifest}
    requests = {(m["operationId"], m["file"]) for m in manifest if m["kind"] == "request"}
    fails = 0
    for f in sorted(p.name for p in ex_dir.glob("*.json") if p.name != "manifest.json"):
        if f not in listed:
            print(f"FAIL {f}: manifest.json에 없음")
            fails += 1
    for m in manifest:
        name, op_id, kind = m["file"], m["operationId"], m["kind"]
        # 의미 검사는 pair가 없는 응답을 건너뛰므로 잘못된 연결을 먼저 잡는다.
        if "pair" in m or m.get("expect") == "semantic_fail":
            if kind != "response" or (op_id, m.get("pair")) not in requests:
                print(f"FAIL {name}: pair에 같은 API의 요청 예시를 지정해야 함")
                fails += 1
                continue
        where, op = find_op(sdoc, op_id)
        if kind == "request":
            body = resolve(sdoc, op["requestBody"])
        else:
            code = str(m["httpStatus"])
            if code not in op["responses"]:
                print(f"FAIL {name}: {where}에 {code} 응답이 계약에 없음")
                fails += 1
                continue
            body = resolve(sdoc, op["responses"][code])
        schema_ref = body["content"]["application/json"]["schema"]
        root = dict(sdoc)
        root["$ref"] = schema_ref["$ref"] if "$ref" in schema_ref else None
        if root["$ref"] is None:
            root.pop("$ref")
            root.update(schema_ref)
        data = json.loads((ex_dir / name).read_text(encoding="utf-8"))
        errors = sorted(Draft202012Validator(root).iter_errors(data), key=lambda e: list(e.path))
        tag = f"[{where} {kind}{' ' + str(m.get('httpStatus')) if kind == 'response' else ''}]"
        if m.get("expect") == "schema_fail":
            if errors:
                first = "/".join(map(str, errors[0].path)) or "(맨 위)"
                print(f"ok   {name} {tag} 틀린 예시를 잡음 → {first}: {errors[0].message[:80]}")
            else:
                fails += 1
                print(f"FAIL {name} {tag} 틀린 예시인데 검사가 못 잡음")
            continue
        if errors:
            fails += 1
            for e in errors:
                loc = "/".join(map(str, e.path)) or "(맨 위)"
                print(f"FAIL {name} [{where} {kind}] {loc}: {e.message}")
        else:
            print(f"ok   {name} {tag}")
    print(f"\n{len(manifest)}개 중 실패 {fails}")
    return 1 if fails else 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print(__doc__)
        sys.exit(2)
    sys.exit(main(sys.argv[1], sys.argv[2]))
