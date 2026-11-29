#!/usr/bin/env bash
# 1회차 나머지: 가상 스레드 · WebFlux · WebFlux 기본 풀(함정) → 늦은 답 → SSE → 한 홉
# 가짜 AI(9100)는 켜져 있어야 함. 사용: bash scripts/run_rest.sh
set -u
cd "$(dirname "$0")/.."
bash scripts/run_suite.sh vt 1
bash scripts/run_suite.sh flux 1
bash scripts/run_suite.sh flux-defaultpool 1 50,200,500 20

# 늦은 답 · SSE: WebFlux(8082) + MVC(8081, 취소 비교용)를 켜 둠
java -Xms256m -Xmx512m -jar guide-webflux/target/guide-webflux.jar > results/flux-late.log 2>&1 &
java -Xms256m -Xmx512m -jar guide-mvc/target/guide-mvc.jar > results/mvc-late.log 2>&1 &
for i in $(seq 1 60); do curl -s -o /dev/null http://127.0.0.1:8082/bench/stats && curl -s -o /dev/null http://127.0.0.1:8081/bench/stats && break; sleep 1; done
powershell -NoProfile -File scripts/cpu_top.ps1 -Tag "late round1 before" | tail -1
for mode in burst continuous; do
  for p in none phone snapshot cancel; do
    java -Dstdout.encoding=UTF-8 loadgen/LateAnswerSim.java --policy $p --mode $mode --users 50 --duration 60
  done
done
powershell -NoProfile -File scripts/cpu_top.ps1 -Tag "sse/hop round1 before" | tail -1
java -Dstdout.encoding=UTF-8 loadgen/SseBench.java 20
java -Dstdout.encoding=UTF-8 loadgen/HopBench.java
echo REST_DONE
