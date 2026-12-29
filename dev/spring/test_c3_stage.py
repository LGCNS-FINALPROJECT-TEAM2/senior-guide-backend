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

def existing_permissions(connect, ops, guide):
    migration = (ROOT / "dev/spring/restrict_guide_reads.sql").read_text()
    # Recreate the old direct grant and verify that a failed migration rolls back.
    ops.execute("GRANT SELECT ON ops.app_category TO dotori_guide")
    def expect_rollback():
        try:
            ops.execute(migration)
        except psycopg.errors.RaiseException:
            ops.execute("ROLLBACK")
        else:
            raise RuntimeError("unsafe permissions accepted")
        require(ops.execute("""
            SELECT EXISTS (SELECT FROM information_schema.role_table_grants
             WHERE grantee='dotori_guide' AND table_schema='ops'
               AND table_name='app_category' AND privilege_type='SELECT')
        """).fetchone()[0])

    ops.execute("GRANT SELECT(category) ON ops.app_category TO PUBLIC")
    expect_rollback()
    ops.execute("REVOKE SELECT(category) ON ops.app_category FROM PUBLIC")
    with connect("postgres") as db:
        db.execute("CREATE ROLE dotori_ops_reader NOLOGIN")
        db.execute("CREATE ROLE dotori_c3_publisher NOLOGIN")
        db.execute("CREATE ROLE c3_test_member NOLOGIN")
        db.execute("GRANT c3_test_member TO dotori_guide WITH INHERIT FALSE")
        for role in ("dotori_ops_reader", "dotori_c3_publisher"):
            db.execute("GRANT " + role + " TO c3_test_member")
            expect_rollback()
            db.execute("REVOKE " + role + " FROM c3_test_member")
        db.execute("REVOKE c3_test_member FROM dotori_guide")
    for _ in range(2):
        ops.execute(migration)
        denied(guide, "SELECT * FROM ops.app_category")
        denied(guide, "SELECT * FROM ops.application")
        require(guide.execute("SELECT support FROM ops.app_support").fetchone()==("SUPPORTED",))
    print("Existing permissions: 3 unsafe grants rolled back, restricted twice")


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
        require(ops.execute("SELECT support,classified_by FROM ops.app_category").fetchone()==("LEARNING","MANUAL"))
        require(guide.execute("SELECT package,category,support,reason FROM ops.app_support WHERE package=%s",
                              (PKG,)).fetchone()==(PKG,good["category"],"SUPPORTED",None))
        denied(guide,"SELECT * FROM ops.app_category")
        require(not guide.execute("SELECT has_any_column_privilege(current_user,'ops.app_category','SELECT')").fetchone()[0])
        existing_permissions(connect, ops, guide)
        require(head() == first)
        denied(guide,"SELECT ops.publish_korail(NULL,1,NULL)")
        require(not guide.execute("SELECT consent FROM account.consent_current").fetchone()[0])
        for conn,cmd in [(guide,"SELECT * FROM ops.application"),(guide,"DELETE FROM ops.map_release"),(guide,"UPDATE ops.app_category SET reason='test', support='BLOCKED'"),
                         (guide,"SELECT * FROM account.sentinel"),(guide,"CREATE TABLE ops.extra(x int)"),(guide,"UPDATE account.consent_current SET consent=true"),
                         (account,"SELECT * FROM ops.map_release"),(account,"SELECT * FROM guide.sentinel"),
                         (ops,"SELECT * FROM guide.sentinel"),(ops,"SELECT * FROM account.sentinel")]:
            denied(conn,cmd)
        print("Roles: 3 guide reads, 1 owner read, 12 denials")
        manifest = load_file(examples / "manifest.json")
        names = [entry["file"] for entry in manifest if entry["expect"] == "fail"]
        if not names or len(names) != len(set(names)):
            raise RuntimeError("Empty or duplicate rejection fixtures in manifest.json")
        actual = {path.name for path in examples.glob("bad*.json") if path.is_file()}
        if set(names) != actual:
            raise RuntimeError("Rejection fixtures differ from manifest.json")
        bad = [load_file(examples / name) for name in names]
        old=dict(good,schema_version="c3/0.4.0")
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
        print(f"Rejected {len(bad)} bad maps, old schema, synthetic private marker and {len(extra)} unusable routes; active release preserved")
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
