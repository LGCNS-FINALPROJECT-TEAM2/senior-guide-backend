package com.dotori.guide.flow;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * C2 pick의 history(최근 3단계에서 고른 칸 글자, PickInput.history[].picked)를 세션별로 쌓는다.
 *
 * <p>규칙(12/22 팀 회의 답): 새 snapshotId로 온 next에서만, 직전에 서버가 짚은 칸(GUIDE target)을 1건 더한다.
 * 같은 requestId 재전송(= 이미 본 snapshotId) · WAIT 뒤 다시 묻기 · 안내 중(GUIDING)이 아닐 때는 기록하지 않는다.
 *
 * <p>버튼 글자는 화면 글자라 DB(guide_session, V1 「화면 글자는 두지 않는다」)에 넣지 않고 메모리에만 둔다.
 * 진행 중 AI 작업 표(MemoryInFlightJobs)와 같이 서버 한 대 기준이고, 서버가 다시 뜨면 비어서 시작한다.
 */
@Component
class PickHistory {

    static final int KEEP = 3;
    /** 이미 본 화면 번호를 몇 개까지 기억할지(늦게 온 옛 화면 재전송을 새 화면으로 보지 않게). */
    private static final int SEEN = 16;

    private final boolean enabled;
    private final Duration idleTtl;
    private final Clock clock;
    private final Map<String, State> bySession = new ConcurrentHashMap<>();

    PickHistory(@Value("${dotori.ai.pick-history.enabled:true}") boolean enabled,
                @Value("${dotori.ai.pick-history.idle-ttl:30m}") Duration idleTtl,
                Clock clock) {
        this.enabled = enabled;
        this.idleTtl = idleTtl;
        this.clock = clock;
    }

    private static final class State {
        final Deque<String> picks = new ArrayDeque<>();
        final LinkedHashSet<String> seen = new LinkedHashSet<>();
        String current;
        String pending;
        Instant touched;
    }

    /**
     * 새로 AI에 물을 때(WAIT 재조회가 아닐 때) 부른다. 처음 보는 화면이면 직전에 짚은 칸을 기록한 뒤,
     * 이번 pick에 넣을 history를 오래된 것부터 돌려준다.
     */
    List<Map<String, Object>> onScreen(String sessionId, String snapshotId, boolean guiding) {
        if (!enabled) {
            return List.of();
        }
        Instant now = clock.instant();
        sweep(now);
        State st = bySession.computeIfAbsent(sessionId, k -> new State());
        synchronized (st) {
            st.touched = now;
            if (!st.seen.contains(snapshotId)) {
                st.seen.add(snapshotId);
                if (st.seen.size() > SEEN) {
                    st.seen.remove(st.seen.iterator().next());
                }
                st.current = snapshotId;
                if (guiding && st.pending != null) {
                    st.picks.addLast(st.pending);
                    while (st.picks.size() > KEEP) {
                        st.picks.removeFirst();
                    }
                }
                st.pending = null;
            }
            List<Map<String, Object>> out = new ArrayList<>(st.picks.size());
            st.picks.forEach(p -> out.add(Map.of("picked", p)));
            return out;
        }
    }

    /** GUIDE로 칸을 짚었을 때. 지금 화면(가장 최근에 처음 본 snapshotId)의 답일 때만 다음 화면에서 기록할 몫으로 둔다. */
    void guided(String sessionId, String snapshotId, String label) {
        if (!enabled || label == null || label.isBlank()) {
            return;
        }
        State st = bySession.get(sessionId);
        if (st == null) {
            return;
        }
        synchronized (st) {
            if (snapshotId.equals(st.current)) {
                st.pending = label;
            }
        }
    }

    /** 안내가 끝나면 버린다. */
    void clear(String sessionId) {
        bySession.remove(sessionId);
    }

    private void sweep(Instant now) {
        Instant cut = now.minus(idleTtl);
        bySession.entrySet().removeIf(e -> e.getValue().touched != null && e.getValue().touched.isBefore(cut));
    }
}
