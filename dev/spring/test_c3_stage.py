"""Rehearse in a NEW, private PostgreSQL instance, never in the configured database.
Pass the bin directory of a PostgreSQL 17 installation, plus a temporary parent directory.
"""
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from pathlib import Path
from tempfile import TemporaryDirectory
import sys
import subprocess
import copy
import psycopg
from publish_c3 import ROOT, Hold, load_file, publish, PKG

@contextmanager
def fresh(bindir, temp):
    with TemporaryDirectory(dir=temp,prefix="c3-") as name:
        root=Path(name).resolve()
        data=root/"pg"
        ctl=[str(bindir/"pg_ctl"),"-D",str(data),"-w","-t","40"]
        subprocess.run([str(bindir/"initdb"),"-D",str(data),"-U","postgres","--no-locale","--encoding=UTF8","--auth-local=trust","--auth-host=reject"],check=True,stdout=subprocess.DEVNULL)
        with (data/"postgresql.conf").open("a") as f:
            f.write("\nlisten_addresses = ''\nunix_socket_directories = '"+str(root).replace("'","''")+"'\nlog_statement = 'none'\n")
        subprocess.run(ctl+["-l",str(root/"stage.log"),"start"],check=True,stdout=subprocess.DEVNULL)
        try:
            yield lambda user: psycopg.connect(host=str(root),port=5432,dbname="postgres",user=user,autocommit=True,connect_timeout=3)
        finally:
            subprocess.run(ctl+["stop","-m","fast"],check=True,stdout=subprocess.DEVNULL)

def require(ok):
    if not ok:
        raise RuntimeError("unexpected test result")

def denied(conn,stmt):
    try:
        conn.execute(stmt)
    except psycopg.errors.InsufficientPrivilege:
        return
    raise RuntimeError("unexpected privilege")

def run(connect):
    with connect("postgres") as db:
        for service in ["account","guide","ops"]:
            db.execute("CREATE ROLE dotori_"+service+" LOGIN")
            db.execute("CREATE SCHEMA "+service+" AUTHORIZATION dotori_"+service)
        db.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC")
        db.execute("CREATE TABLE guide.sentinel(x int); CREATE TABLE account.sentinel(x int);")
        db.execute("CREATE TABLE account.current_flags(consent boolean); INSERT INTO account.current_flags VALUES(false); CREATE VIEW account.consent_current AS SELECT consent FROM account.current_flags; GRANT USAGE ON SCHEMA account TO dotori_guide; GRANT SELECT ON account.consent_current TO dotori_guide;")
    examples=ROOT/"contracts/examples/korail-map"
    good=load_file(examples/"ok01-korail-map.json")
    sql=(ROOT/"dev/spring/c3-ops.sql").read_text()
    with connect("dotori_ops") as ops, connect("dotori_guide") as guide, connect("dotori_account") as account:
        ops.execute(sql)
        def head():
            return guide.execute("SELECT map_version,body FROM ops.map_release WHERE package=%s ORDER BY map_version DESC LIMIT 1",(PKG,)).fetchone()
        require(publish(ops,good,0)==1)
        first=head()
        require(first[0]==1 and first[1]["map_version"]==1 and good["map_version"]==4)
        require(guide.execute("SELECT support,classified_by FROM ops.app_category").fetchone()==("LEARNING","MANUAL"))
        require(guide.execute("SELECT support FROM ops.app_support").fetchone()[0]=="SUPPORTED")
        denied(guide,"SELECT ops.publish_korail(NULL,1,NULL)")
        require(not guide.execute("SELECT consent FROM account.consent_current").fetchone()[0])
        for conn,cmd in [(guide,"SELECT * FROM ops.application"),(guide,"DELETE FROM ops.map_release"),(guide,"UPDATE ops.app_category SET reason='test', support='BLOCKED'"),
                         (guide,"SELECT * FROM account.sentinel"),(guide,"CREATE TABLE ops.extra(x int)"),(guide,"UPDATE account.consent_current SET consent=true"),
                         (account,"SELECT * FROM ops.map_release"),(account,"SELECT * FROM guide.sentinel"),
                         (ops,"SELECT * FROM guide.sentinel"),(ops,"SELECT * FROM account.sentinel")]:
            denied(conn,cmd)
        print("Roles: 4 permitted reads, 11 denials")
        bad=[load_file(f) for f in sorted(examples.glob("bad*.json"))]
        require(len(bad)==10)
        old=dict(good,schema_version="c3/0.3.0")
        fake=copy.deepcopy(good)
        fake["features"][0]["name"]="synthetic@example.invalid"
        extra = []
        for changes in [{"status":"STALE"}, {"valid":{"from":"7.1.6"}}, {"status":"CANDIDATE"}]:
            doc = copy.deepcopy(good)
            next(e for e in doc["edges"] if e["id"]=="e08-search").update(changes)
            extra.append(doc)
        for doc in bad+[old,fake]+extra:
            try:
                publish(ops,doc,1)
            except Hold:
                require(head()==first)
            else:
                raise RuntimeError("bad map accepted")
        print("Rejected 10 bad maps, old schema, synthetic private marker and 3 unusable routes; active release preserved")
        changed=copy.deepcopy(good)
        changed["features"][0]["name"]="수정 예시"
        def race(_):
            with connect("dotori_ops") as c:
                try:
                    return publish(c,changed,1)
                except Hold as ex:
                    require(str(ex)=="STALE_HEAD")
                    return None
        with ThreadPoolExecutor(2) as pool:
            results=list(pool.map(race,range(2)))
        require(results.count(2)==1 and results.count(None)==1)
        require(publish(ops,None,2,restore=1)==3)
        require(ops.execute("SELECT array_agg(restored_from ORDER BY map_version),bool_and(released_at=(body->>'published_at')::timestamptz) FROM ops.map_release").fetchone()==([None,None,1],True))
        rev,body=head()
        require(rev==3 and body==dict(first[1],map_version=3,published_at=body["published_at"]))
        ops.execute("UPDATE ops.application SET enabled=false")
        require(guide.execute("SELECT support FROM ops.app_support").fetchone()[0]=="LEARNING")
        ops.execute("UPDATE ops.application SET enabled=true")
        require(guide.execute("SELECT support FROM ops.app_support").fetchone()[0]=="SUPPORTED")
        for state in ["BLOCKED","EXCLUDED"]:
            ops.execute("UPDATE ops.app_category SET reason='test', support=%s",(state,))
            require(guide.execute("SELECT support,reason FROM ops.app_support").fetchone()==(state,"test"))
            try: publish(ops,good,3)
            except Hold as e: require(str(e)=="SUPPORT_POLICY" and head()[0]==3)
            else: raise RuntimeError("blocked release accepted")
        print("Race: one of two commits. Rev 1 restored as 3. BLOCKED and EXCLUDED did not publish.")
    print("PASS: private PostgreSQL rehearsal")

if __name__=="__main__":
    with fresh(Path(sys.argv[1]).resolve(),sys.argv[2]) as factory:
        run(factory)
