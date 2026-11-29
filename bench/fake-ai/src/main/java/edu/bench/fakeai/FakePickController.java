package edu.bench.fakeai;

import edu.bench.common.AiPick;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

/**
 * POST /ai/v1/pick 흉내.
 *  - 보통 2.6초(시제품 실제 가운데값), 10%는 5초(시제품 90% 값 4.9초 근처의 느린 꼬리)
 *  - 헤더 X-Fake-Delay-Ms 로 지연을 바꿀 수 있음(한 홉 비용 잴 때 0으로)
 *  - 기다리는 동안 스레드를 잡지 않음(Mono.delay = 타이머만 걸어 둠) → 가짜 AI가 병목이 되지 않게
 *  - 몇 번 시작 · 끝 · 취소됐는지 세어 둠 → 「낭비된 AI 호출」 실험에 씀
 */
@RestController
public class FakePickController {

    @Value("${fake.base-ms:2600}") long baseMs;
    @Value("${fake.slow-ms:5000}") long slowMs;
    @Value("${fake.slow-ratio:0.10}") double slowRatio;

    final AtomicLong started = new AtomicLong();
    final AtomicLong completed = new AtomicLong();
    final AtomicLong cancelled = new AtomicLong();
    final AtomicLong inFlight = new AtomicLong();
    final AtomicLong maxInFlight = new AtomicLong();
    final AtomicLong busyMs = new AtomicLong();        // AI가 「일한」 시간 합(끝난 건 전부, 취소된 건 취소까지)
    volatile long lastCancelAtMs = 0;                  // 마지막 취소를 알아챈 시각(취소 속도 실험용)

    @PostMapping("/ai/v1/pick")
    public Mono<AiPick.Response> pick(@RequestBody AiPick.Request req,
                                      @RequestHeader(value = "X-Fake-Delay-Ms", required = false) Long forced) {
        long delay = forced != null ? forced
                : (ThreadLocalRandom.current().nextDouble() < slowRatio ? slowMs : baseMs);
        long[] t0 = new long[1];
        return Mono.delay(Duration.ofMillis(delay))
                .map(x -> answer(req))
                .doOnSubscribe(s -> {                     // 요청이 들어와 AI가 「생각 시작」
                    t0[0] = System.currentTimeMillis();
                    started.incrementAndGet();
                    maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                })
                .doOnSuccess(r -> {                       // 끝까지 생각해서 답을 냄
                    completed.incrementAndGet();
                    inFlight.decrementAndGet();
                    busyMs.addAndGet(delay);
                })
                .doOnCancel(() -> {                       // 서버가 연결을 끊어 중간에 그만둠
                    cancelled.incrementAndGet();
                    inFlight.decrementAndGet();
                    lastCancelAtMs = System.currentTimeMillis();
                    busyMs.addAndGet(System.currentTimeMillis() - t0[0]);
                });
    }

    /** 「주문」이 들어간 칸이 있으면 그걸, 없으면 첫 칸을 고름(판단 품질은 이 실험의 대상이 아님) */
    private AiPick.Response answer(AiPick.Request req) {
        int pick = req.candidates().stream().filter(c -> c.text().contains("주문"))
                .mapToInt(AiPick.Candidate::idx).findFirst()
                .orElse(req.candidates().isEmpty() ? 0 : req.candidates().get(0).idx());
        return new AiPick.Response("TAP", pick, "여기를 눌러 주세요", 0.9);
    }

    @GetMapping("/ai/stats")
    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("started", started.get()); m.put("completed", completed.get());
        m.put("cancelled", cancelled.get()); m.put("inFlight", inFlight.get());
        m.put("maxInFlight", maxInFlight.get()); m.put("busyMs", busyMs.get());
        m.put("lastCancelAtMs", lastCancelAtMs);
        return m;
    }

    @PostMapping("/ai/stats/reset")
    public Map<String, Object> reset() {
        started.set(0); completed.set(0); cancelled.set(0); maxInFlight.set(inFlight.get()); busyMs.set(0);
        return stats();
    }
}
