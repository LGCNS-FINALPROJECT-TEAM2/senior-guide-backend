"""Publish a reviewed Korail candidate from disk using a local PostgreSQL connection.
Default is offline validation. Never log raw input, database credentials or SQL errors.
"""
import argparse
from collections import defaultdict, deque
from datetime import datetime, timezone
import copy
import json
from pathlib import Path
import re
import sys

from jsonschema import Draft202012Validator
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "contracts" / "tools"))
from check_map import semantics

SCHEMA = json.loads((ROOT / "contracts"/"c3-connectome.schema.json").read_text(encoding="utf8"))
VALIDATOR = Draft202012Validator(SCHEMA, format_checker=Draft202012Validator.FORMAT_CHECKER)
PKG = "com.korail.talk"

class Hold(Exception):
    pass

def object_fields(pairs):
    item = dict(pairs)
    if len(item) != len(pairs):
        raise Hold("DUPLICATE_FIELD")
    return item

def load_file(path):
    with Path(path).open("rb") as f:
        raw = f.read(8*1024*1024+1)
    if len(raw)>8*1024*1024:
        raise Hold("FILE_LIMIT")
    return json.loads(raw.decode("utf-8-sig"),object_pairs_hook=object_fields)

def validate(doc, app_version="7.1.5"):
    raw = json.dumps(doc,ensure_ascii=False,allow_nan=False)
    if re.search(r'(?<!\d)(?:01[016789]|\+82[- ]?10)[. -]?\d{3,4}[. -]?\d{4}(?!\d)|[\w.+-]+@[\w.-]+\.[a-z]{2,}|(?<!\d)(?:\d{4}[ -]?){3}\d{4}(?!\d)|(?<!\d)\d{6}[- ]?[1-8]\d{6}(?!\d)|bearer\s+\S+|eyJ[\w-]{8,}\.[\w-]+\.',raw,re.I):
        raise Hold("REVIEW_PRIVATE_DATA")
    if not VALIDATOR.is_valid(doc):
        raise Hold("C3_SCHEMA")
    problems=semantics(doc)
    if problems:
        raise Hold("C3_SEMANTICS")
    if (doc["package"]!=PKG or doc["schema_version"]!="c3/0.4.0"
            or doc.get("category")!="TRAVEL_AND_LOCAL"
            or not any(f["key"]=="book_ticket" for f in doc["features"])):
        raise Hold("WRONG_TARGET")
    if len(doc["features"]) != len({f["key"] for f in doc["features"]}):
        raise Hold("DUPLICATE_FEATURE")
    def version(text):
        if not re.fullmatch(r"[0-9]{1,9}(?:\.[0-9]{1,9}){0,7}",text):
            raise Hold("UNSUPPORTED_VERSION")
        parts=tuple(int(p) for p in text.split("."))
        return parts+(0,)*(8-len(parts))
    for bounds in [doc["app_version_range"]]+[x["valid"] for x in doc["screens"]+doc["edges"] if "valid" in x]:
        lo=version(bounds["from"])
        if bounds.get("to") is not None and version(bounds["to"])<lo:
            raise Hold("REVERSED_RANGE")

    current = version(app_version)
    def fits(bounds):
        return version(bounds["from"]) <= current and (
            bounds.get("to") is None or current <= version(bounds["to"]))
    if not fits(doc["app_version_range"]):
        raise Hold("UNSUPPORTED_APP_VERSION")

    screens = {x["key"]:x["risk"] for x in doc["screens"] if "valid" not in x or fits(x["valid"])}
    for feature in doc["features"]:
        route = feature["route"]
        if (not set(route).issubset(screens) or feature["done"]["screen"] != route[-1]
                or (feature["key"] == "book_ticket" and len(route) < 2)):
            raise Hold("INCOMPLETE_ROUTE")
        links = defaultdict(set)
        for edge in doc["edges"]:
            if (edge["status"] == "ACTIVE" and edge.get("feature") in (None, feature["key"])
                    and edge["from"] in screens and edge["to"] in screens
                    and screens[edge["from"]] != "STOP"
                    and ("valid" not in edge or fits(edge["valid"]))):
                links[edge["from"]].add(edge["to"])
        for n, (src, dst) in enumerate(zip(route, route[1:]), 1):
            later = set(route[n+1:]) - {dst}
            seen, queue = {src}, deque([src])
            while queue and dst not in seen:
                for key in links[queue.popleft()] - seen - later:
                    seen.add(key)
                    queue.append(key)
            if dst not in seen:
                raise Hold("NO_ACTIVE_ROUTE")

def publish(conn, source, expected, restore=None, *, app_version="7.1.5"):
    from psycopg.types.json import Jsonb
    with conn.transaction():
        conn.execute("SET LOCAL lock_timeout = '3s'")
        conn.execute("SET LOCAL statement_timeout = '8s'")
        if conn.execute("SELECT current_user").fetchone()[0]!="dotori_ops":
            raise Hold("OPS_ROLE_REQUIRED")
        conn.execute("SELECT pg_advisory_xact_lock(hashtext(%s))",(PKG,))
        current=conn.execute("SELECT COALESCE(max(map_version),0) FROM ops.map_release WHERE package=%s",(PKG,)).fetchone()[0]
        if expected != current:
            raise Hold("STALE_HEAD")
        if restore is not None:
            old=conn.execute("SELECT body FROM ops.map_release WHERE package=%s AND map_version=%s",(PKG,restore)).fetchone()
            if not old or restore>=current:
                raise Hold("RESTORE_SOURCE")
            source=old[0]
        validate(source, app_version)
        new=copy.deepcopy(source)
        new.update(map_version=current+1,published_at=datetime.now(timezone.utc).isoformat(timespec="seconds"))
        validate(new, app_version)
        conn.execute("INSERT INTO ops.application (package,name) VALUES (%s,%s) ON CONFLICT DO NOTHING",(PKG,"코레일톡"))
        if not conn.execute("SELECT enabled FROM ops.application WHERE package=%s FOR UPDATE",(PKG,)).fetchone()[0]:
            raise Hold("APP_DISABLED")
        st=conn.execute("""INSERT INTO ops.app_category AS c(package,category,support) VALUES(%s,%s,'SUPPORTED')
                         ON CONFLICT(package) DO UPDATE SET support='SUPPORTED',category=excluded.category
                         WHERE c.support IN ('SUPPORTED','LEARNING') AND (c.category IS NULL OR c.category=excluded.category)
                         RETURNING support""",(PKG,new["category"])).fetchone()
        if st is None:
            raise Hold("SUPPORT_POLICY")
        conn.execute("INSERT INTO ops.map_release(package,map_version,body) VALUES (%s,%s,%s)",(PKG,current+1,Jsonb(new)))
        saved=conn.execute("SELECT body FROM ops.map_release WHERE package=%s AND map_version=%s",(PKG,current+1)).fetchone()
        if not saved or saved[0]!=new:
            raise Hold("READ_BACK")
        return current+1

def main():
    p=argparse.ArgumentParser(description=__doc__)
    g=p.add_mutually_exclusive_group(required=True)
    g.add_argument("--file",type=Path)
    g.add_argument("--restore",type=int)
    p.add_argument("--app-version", required=True, help="installed Korail version, e.g. 7.1.5")
    p.add_argument("--expect",type=int)
    p.add_argument("--apply",action="store_true")
    p.add_argument("--reviewed",action="store_true",help="approved map and privacy review")
    args=p.parse_args()
    try:
        data=load_file(args.file) if args.file else None
        if args.file:
            validate(data, args.app_version)
        if not args.apply and args.file:
            print("PASS: preflight only, no database changes")
            return 0
        if not args.reviewed or not args.apply or args.expect is None or args.expect<0:
            raise Hold("REVIEW_AND_HEAD_REQUIRED")
        import psycopg
        with psycopg.connect(host="127.0.0.1",user="dotori_ops",connect_timeout=4,autocommit=True) as conn:
            rev=publish(conn,data,args.expect,args.restore, app_version=args.app_version)
        print("PASS: committed and verified revision",rev)
        return 0
    except Hold as ex:
        print("HOLD:",str(ex))
    except Exception:
        print("HOLD: input or database check failed")
    return 1

if __name__=="__main__":
    raise SystemExit(main())
