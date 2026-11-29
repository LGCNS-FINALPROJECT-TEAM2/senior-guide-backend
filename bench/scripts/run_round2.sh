#!/usr/bin/env bash
# 2회차(새벽 3시): 핵심 측정(200 · 500명)을 한 번 더 + 핵심 발견(망 지연 경합) 다시 확인 + WebFlux 풀을 넉넉히 준 2000명
# 사용: bash scripts/run_round2.sh [시작 시각 HH:MM, 기본 03:00]
set -u
cd "$(dirname "$0")/.."
at=${1:-03:00}
target=$(date -d "2026-11-28 $at" +%s)
while [ "$(date +%s)" -lt "$target" ]; do sleep 30; done
echo "ROUND2_START $(date)"
for t in mvc vt vt-clientvt flux; do
  bash scripts/run_suite.sh $t 2 200,500 30
done
# 풀을 넉넉히(4000) 준 WebFlux 2000명: 「WebFlux 자체 한계」 확인
java -Xms256m -Xmx512m -jar guide-webflux/target/guide-webflux.jar --guide.ai.pool-max=4000 > results/flux-pool4000.log 2>&1 &
for i in $(seq 1 60); do curl -s -o /dev/null http://127.0.0.1:8082/bench/stats && break; sleep 1; done
powershell -NoProfile -File scripts/cpu_top.ps1 -Tag "flux-pool4000 round2 before" | tail -1
java -Dstdout.encoding=UTF-8 loadgen/LoadTest.java --url http://127.0.0.1:8082/v1/guide/next --users 2000 --duration 20 --warmup 5 --label flux-pool4000 --round 2 --out results/load.jsonl
# 같은 서버로 늦은 답 핵심 확인(slow · 망 지연)
powershell -NoProfile -File scripts/cpu_top.ps1 -Tag "late round2 before" | tail -1
for p in none snapshot snapshot+phone cancel cancel+phone; do
  java -Dstdout.encoding=UTF-8 loadgen/LateAnswerSim.java --policy $p --mode slow --users 50 --duration 60 --net 50-300 --round 2
done
for pid in $(netstat -ano | grep ":8082 " | grep LISTENING | awk '{print $5}' | sort -u); do taskkill //F //PID "$pid" > /dev/null 2>&1; done
echo "ROUND2_DONE $(date)"
