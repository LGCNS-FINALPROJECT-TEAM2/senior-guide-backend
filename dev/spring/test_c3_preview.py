"""Exercise only a fresh, disposable Podman smoke DB. Requires SSH local forwarding."""
import base64
import copy
import http.client
import json
import re
import secrets
import socket
import subprocess
import sys
import time
from contextlib import contextmanager
from statistics import median

import jwt
import psycopg
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat
from publish_c3 import ROOT, Hold, load_file, publish

def require(cond, why):
    if not cond:
        raise RuntimeError(why)

@contextmanager
def tunnel(ssh):
    destinations = subprocess.check_output(ssh + [
        "podman port dotori-c3-smoke-api 8080/tcp && podman port dotori-c3-smoke-db 5432/tcp"
    ], text=True).splitlines()
    require(len(destinations)==2, "missing smoke bindings")
    forwards, ports = [], []
    for target in destinations:
        require(re.fullmatch(r"127\.0\.0\.1:\d+",target), "unexpected address")
        with socket.socket() as s:
            s.bind(("127.0.0.1",0))
            port = s.getsockname()[1]
        ports.append(port)
        forwards.extend(["-L",f"127.0.0.1:{port}:{target}"])
    proc = subprocess.Popen(ssh[:-1]+["-o","ExitOnForwardFailure=yes","-N",*forwards,ssh[-1]])
    try:
        for _ in range(80):
            if proc.poll() is not None:
                raise RuntimeError("SSH forward failed")
            try:
                with socket.create_connection(("127.0.0.1",ports[0]),timeout=1):
                    break
            except OSError:
                time.sleep(0.1)
        else:
            raise RuntimeError("forward not ready")
        yield ports
    finally:
        proc.terminate()
        proc.wait(timeout=5)

def run(ssh, signer, password):
    fixture=load_file(ROOT/"contracts/examples/korail-map/ok01-korail-map.json")
    token=jwt.encode({"sub":"c3-fixture","iss":"dotori-account-dev","exp":int(time.time())+180},
                     signer,algorithm="RS256")
    with tunnel(ssh) as (api, db):
        traces=set()
        def get(path, expected, etag=None, auth=True):
            headers={}
            if auth:
                headers["Authorization"]="Bearer "+token
            if etag:
                headers["If-None-Match"]=etag
            client=http.client.HTTPConnection("127.0.0.1",api,timeout=6)
            try:
                start=time.perf_counter_ns()
                client.request("GET",path,headers=headers)
                res=client.getresponse()
                body=res.read()
                elapsed=(time.perf_counter_ns()-start)/1e6
                require(res.status==expected, f"HTTP {res.status} expected {expected}")
                trace=res.getheader("X-Trace-Id")
                require(trace and trace not in traces, "trace")
                traces.add(trace)
                if expected==304:
                    require(body==b"" and res.getheader("ETag")==etag, "304 body or ETag")
                    return elapsed
                data=json.loads(body)
                if expected>=400:
                    require(data["traceId"]==trace, "error trace")
                return data,res.getheader("ETag")
            finally:
                client.close()
        with psycopg.connect(host="127.0.0.1",port=db,user="dotori_c3_publisher",dbname="dotori",
                             password=password,connect_timeout=4,autocommit=True) as conn:
            require(conn.execute("SELECT NOT has_table_privilege(current_user, 'ops.map_release', 'INSERT,UPDATE,DELETE')").fetchone()[0], "unexpected direct DML")
            base="/v1/maps"
            url=base+"/com.korail.talk?appVersion=7.1.5"
            require(get(base,200)[0]=={"apps":[]}, "not a fresh smoke DB")
            require(get(url,404)[0]["error"]["code"]=="MAP_NOT_FOUND","missing")
            require(publish(conn,fixture,0)==1, "initial revision")
            index=get(base,200)[0]["apps"]
            data,tag=get(url,200)
            require(len(index)==1 and index[0]["map_version"]==1 and tag=='"com.korail.talk-v1-7.1.5"', "first tag")
            require(data==dict(fixture,map_version=1,published_at=data["published_at"]), "download mismatch")
            get(base,401,auth=False)
            get(url,401,tag,auth=False)
            get(base+"/com.korail.talk?appVersion=6.0",404,tag)
            get(base+"/org.missing.app",404)
            get(base+"/com.korail.talk?appVersion=7.1.6",200,tag)
            delays=[get(url,304,tag) for _ in range(20)]
            # Nearest-rank p95, n=20. Includes the SSH tunnel and a new client connection.
            print("304 20/20 | client median %.1f ms | p95 %.1f ms" % (median(delays),sorted(delays)[18]))
            examples = ROOT / "contracts/examples/korail-map"
            manifest = load_file(examples / "manifest.json")
            names = [entry["file"] for entry in manifest if entry["expect"] == "fail"]
            if not names or len(names) != len(set(names)):
                raise RuntimeError("Empty or duplicate rejection fixtures in manifest.json")
            actual = {path.name for path in examples.glob("bad*.json") if path.is_file()}
            if set(names) != actual:
                raise RuntimeError("Rejection fixtures differ from manifest.json")
            for name in names:
                doc = load_file(examples / name)
                try:
                    publish(conn,doc,1)
                except Hold:
                    continue
                raise RuntimeError("bad fixture accepted")
            require(get(url,200)[0]==data,"last good revision")
            print(f"Rejected {len(names)} bad maps; last good revision preserved")
            changed=copy.deepcopy(fixture)
            changed["features"][0]["name"]="수정 시험"
            require(publish(conn,changed,1)==2,"upgrade")
            updated,tag2=get(url,200,tag)
            require(updated["map_version"]==2 and tag!=tag2 and
                    get(base,200)[0]["apps"][0]["map_version"]==2, "stale index")
            require(publish(conn,None,2,restore=1)==3,"restore")
            restored,tag3=get(url,200,tag2)
            require(restored==dict(data,map_version=3,published_at=restored["published_at"])
                    and tag3!=tag2, "restore body")
            print("PASS: HTTP",len(traces),"unique traces; published, updated and restored; fixture only")

if __name__=="__main__":
    host=sys.argv[1]
    require(re.fullmatch("[A-Za-z0-9][A-Za-z0-9._-]*",host), "use SSH alias")
    ssh=["ssh","-o","BatchMode=yes","-o","StrictHostKeyChecking=yes","-o","ConnectTimeout=6",host]
    signer=rsa.generate_private_key(public_exponent=65537,key_size=2048)
    public=base64.b64encode(signer.public_key().public_bytes(Encoding.DER,PublicFormat.SubjectPublicKeyInfo))
    password=secrets.token_hex(32)
    cmd="cd ~/dotori-maps-1222 && bash ./c3-podman.sh smoke "
    subprocess.run(ssh+[cmd+"create"],input=public+b"\n"+password.encode()+b"\n",check=True)
    try:
        run(ssh,signer,password)
    finally:
        subprocess.run(ssh+[cmd+"clean"],check=True)
