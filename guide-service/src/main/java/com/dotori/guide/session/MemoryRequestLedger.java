package com.dotori.guide.session;

import com.dotori.guide.api.GuideDtos.IntentResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 서버 메모리에 두는 요청 기록. 진행 중 AI 작업 표(MemoryInFlightJobs)와 같이 서버 한 대 기준이고, 서버가 다시 뜨면 비어서 시작한다.
 * 세션이 끝나면 지우고, 30분 동안 안 쓴 세션(C1 세션 만료)도 지운다.
 */
@Component
class MemoryRequestLedger implements RequestLedger {

    private static final Duration IDLE_TTL = Duration.ofMinutes(30);
    /** 세션 하나가 메모리를 끝없이 쓰지 않게 둔 안전 상한. 넘으면 오래된 요청부터 잊는다. */
    private static final int MAX_REQUESTS = 200;

    private final Map<String, MemoryTurns> bySession = new ConcurrentHashMap<>();
    private final Clock clock;

    MemoryRequestLedger(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Turns of(String sessionId) {
        Instant now = clock.instant();
        Instant cut = now.minus(IDLE_TTL);
        bySession.entrySet().removeIf(e -> e.getValue().touched.isBefore(cut));
        MemoryTurns t = bySession.computeIfAbsent(sessionId, k -> new MemoryTurns(now));
        t.touched = now;
        return t;
    }

    @Override
    public void clear(String sessionId) {
        bySession.remove(sessionId);
    }

    int size() {
        return bySession.size();
    }

    private record Key(String requestId, String utteranceId) {
    }

    private static final class MemoryTurns implements Turns {

        private final Map<Key, IntentResponse> byRequest = new LinkedHashMap<>();
        private final Map<String, IntentResponse> byUtterance = new HashMap<>();
        private final Set<String> counted = new HashSet<>();
        private volatile Instant touched;

        MemoryTurns(Instant now) {
            this.touched = now;
        }

        @Override
        public synchronized IntentResponse replay(String requestId, String utteranceId, boolean waiting) {
            IntentResponse same = byRequest.get(new Key(requestId, utteranceId));
            boolean waited = same != null && "WAIT".equals(same.status());
            if (same != null && !waited) {
                return same;
            }
            IntentResponse last = waited || waiting ? byUtterance.get(utteranceId) : null;
            return last == null ? null : last.withRequestId(requestId);
        }

        @Override
        public synchronized IntentResponse lastOf(String utteranceId) {
            return byUtterance.get(utteranceId);
        }

        @Override
        public synchronized void record(IntentResponse r) {
            byRequest.put(new Key(r.requestId(), r.utteranceId()), r);
            if (!"WAIT".equals(r.status())) {
                byUtterance.put(r.utteranceId(), r);
            }
            if (byRequest.size() > MAX_REQUESTS) {
                Key oldest = byRequest.keySet().iterator().next();
                byRequest.remove(oldest);
                byUtterance.remove(oldest.utteranceId());
                counted.remove(oldest.utteranceId());
            }
        }

        @Override
        public synchronized boolean firstCount(String utteranceId) {
            return counted.add(utteranceId);
        }
    }
}
