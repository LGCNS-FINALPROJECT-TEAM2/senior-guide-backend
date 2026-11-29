#!/usr/bin/env bash
# 1회차 추가: 발견 ① · ② 확인 + 더 많은 사용자 + 망 지연이 있을 때 늦은 답
set -u
cd "$(dirname "$0")/.."
bash scripts/run_suite.sh vt-clientvt 1 200,500
bash scripts/run_suite.sh flux-unsized 1 50,200 30
bash scripts/run_suite.sh flux-defaultpool 1 1000,2000 20
bash scripts/run_suite.sh flux 1 1000,2000 20
bash scripts/run_suite.sh vt-clientvt 1 1000,2000 20
bash scripts/run_suite.sh mvc 1 1000 20

java -Xms256m -Xmx512m -jar guide-webflux/target/guide-webflux.jar > results/flux-late2.log 2>&1 &
for i in $(seq 1 60); do curl -s -o /dev/null http://127.0.0.1:8082/bench/stats && break; sleep 1; done
powershell -NoProfile -File scripts/cpu_top.ps1 -Tag "late-net round1 before" | tail -1
for p in none snapshot cancel cancel+phone; do
  java -Dstdout.encoding=UTF-8 loadgen/LateAnswerSim.java --policy $p --mode burst --users 50 --duration 60 --net 50-300
done
for pid in $(netstat -ano | grep ":8082 " | grep LISTENING | awk '{print $5}' | sort -u); do taskkill //F //PID "$pid" > /dev/null 2>&1; done
echo EXTRA_DONE
