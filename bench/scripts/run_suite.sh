#!/usr/bin/env bash
# 서버 하나를 켜고 → CPU 상위 기록 → 부하(10 · 50 · 200 · 500명) → 서버 끄기.
# 가짜 AI(9100)는 미리 켜 둬야 함:  java -Xms256m -Xmx512m -jar fake-ai/target/fake-ai.jar
# 사용: bash scripts/run_suite.sh <mvc|vt|vt-clientvt|flux|flux-defaultpool|flux-unsized> <회차> [users] [duration]
set -u
cd "$(dirname "$0")/.."
target=$1; round=${2:-1}; users=${3:-10,50,200,500}; dur=${4:-30}
JVM="-Xms256m -Xmx512m"
case $target in
  mvc)  jar=guide-mvc/target/guide-mvc.jar; port=8081; extra="" ;;
  vt)   jar=guide-mvc/target/guide-mvc.jar; port=8081; extra="--spring.profiles.active=vt" ;;
  flux) jar=guide-webflux/target/guide-webflux.jar; port=8082; extra="" ;;
  vt-clientvt) jar=guide-mvc/target/guide-mvc.jar; port=8081; extra="--spring.profiles.active=vt --guide.ai.client-executor=virtual" ;;
  flux-defaultpool) jar=guide-webflux/target/guide-webflux.jar; port=8082; extra="--guide.ai.pool-max=0" ;;
  hybrid) jar=guide-hybrid/target/guide-hybrid.jar; port=8083; extra="" ;;
  flux-unsized) jar=guide-webflux/target/guide-webflux.jar; port=8082; extra="--guide.ai.pool-max=-1" ;;
  *) echo "unknown target"; exit 1 ;;
esac
kill_port() {  # 그 포트를 쓰는 자바를 끔
  for pid in $(netstat -ano | grep "127.0.0.1:$1 \|0.0.0.0:$1 \|\[::\]:$1 " | grep LISTENING | awk '{print $5}' | sort -u); do
    taskkill //F //PID "$pid" > /dev/null 2>&1
  done
}
kill_port $port
java $JVM -jar $jar $extra > results/$target.log 2>&1 &
for i in $(seq 1 60); do curl -s -o /dev/null http://127.0.0.1:$port/bench/stats && break; sleep 1; done
powershell -NoProfile -File scripts/cpu_top.ps1 -Tag "$target round$round before" | tail -1
java -Dstdout.encoding=UTF-8 loadgen/LoadTest.java --url http://127.0.0.1:$port/v1/guide/next \
  --users "$users" --duration "$dur" --warmup 5 --label "$target" --round "$round" --out results/load.jsonl
powershell -NoProfile -File scripts/cpu_top.ps1 -Tag "$target round$round after" | tail -1
kill_port $port
