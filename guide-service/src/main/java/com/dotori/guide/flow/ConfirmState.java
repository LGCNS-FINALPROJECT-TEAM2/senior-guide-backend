package com.dotori.guide.flow;

import com.dotori.guide.api.GuideDtos.NextRequest;
import com.dotori.guide.api.GuideDtos.NextResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 세션 하나의 확인 기록({@link ConfirmGate}). 쓰는 쪽이 이 객체로 잠그고 쓴다.
 *
 * <p>지금 화면(now)과 늦게 온 옛 화면(late)을 따로 둔다. 옛 화면의 재조회 · 재전송은 late만 바꾸므로
 * 새로 물은 확인 번호와 새 「네」가 사라지지 않는다(우진님 #55 12/28).
 */
final class ConfirmState {

    /** 다시 보낸 요청에 같은 답을 주려고 기억하는 답 · 요청 번호 · 화면 번호 수. 늦게 온 옛 「네」도 알아보게 넉넉히. */
    private static final int KEEP = 64;

    /** 물었을 때 기억하는 것. 같은 값이 아니면 「네」를 쓰지 않는다. */
    record Asked(String confirmId, Instant expiresAt, String app, Map<String, Object> goal, String label,
                 String role, String amount, String fingerprint) {
    }

    /**
     * 확인과 관련된 답(질문 · 「네」로 짚음 · 「아니요」). app · fingerprint는 WAIT 재조회 때 화면이 그대로인지 봄.
     * guided = 「네」로 짚은 버튼(짚은 답이 아니면 null). 다시 짚기 전에 그 버튼이 그대로인지 봄.
     * declined = 「아니요」 한 버튼과 그 자리(거절이 아니면 null). 재조회 때 그대로인지 봄.
     */
    record Answered(String snapshotId, Map<String, Object> goal, Instant expiresAt, String app,
                    String fingerprint, Asked guided, Declined declined, NextResponse response) {
    }

    /** 「아니요」 한 버튼과 그때 누를 칸 번호. 그때 이미 없었으면 idx는 null. */
    record Declined(Asked asked, Integer idx) {
    }

    /** 확인과 상관없는 끝난 답. 화면 글자는 남기지 않고 화면 전체의 해시만 둔다. */
    record Plain(String snapshotId, Map<String, Object> goal, String screenHash, NextResponse response) {
    }

    static final class Slot {
        final String snapshotId;
        Asked asked;
        /** 「네」를 버리게 한 화면. 이 화면에서 다시 물으면 reason CONFIRM_CHANGED. */
        String changedSnapshot;
        String changedAmount;
        /** 가장 최근에 준 확인 답. 그 뒤 새 요청이 오거나 재조회에서 못 쓰게 되면 null이라 옛 「네」가 살아나지 않는다. */
        Answered latest;

        private Slot(String snapshotId) {
            this.snapshotId = snapshotId;
        }
    }

    final Slot now = new Slot(null);
    private Slot late = new Slot(null);
    private String current;
    private final LinkedHashSet<String> screens = new LinkedHashSet<>();
    private final LinkedHashSet<String> requests = new LinkedHashSet<>();
    private final LinkedHashMap<String, Answered> byRequest = new LinkedHashMap<>();
    private final LinkedHashMap<String, Plain> plain = new LinkedHashMap<>();
    /** 「네 / 아니요」를 실었던 요청 번호. 짚지 못하고 끝난 대답도 다시 온 것인지 알아봄. */
    private final LinkedHashSet<String> answers = new LinkedHashSet<>();
    /** 화면마다 WAIT을 받은 요청 번호. 그 화면의 답이 나오면 이 요청들의 답도 같다. */
    private final LinkedHashMap<String, Set<String>> waited = new LinkedHashMap<>();
    volatile Instant touched;

    /** 요청이 오면 먼저 부른다. 늦게 온 옛 화면이 아니면 지금 화면을 이 화면으로 바꾼다. */
    void arrive(NextRequest req) {
        if (!isLate(req)) {
            current = req.snapshotId();
        }
        add(screens, req.snapshotId());
        add(requests, req.requestId());
    }

    /**
     * 이미 지나간 화면의 재조회(WAITING) · 목록 끝(NO_MOVE) · 재전송(같은 requestId)인지.
     * AI 답을 기다리는 사이 새 화면이 왔으면 그 답도 여기서 옛 화면이 된다. 같은 화면이라도 새 요청이면 옛 것이 아님.
     */
    boolean isLate(NextRequest req) {
        return !req.snapshotId().equals(current) && screens.contains(req.snapshotId())
                && (req.waiting() || req.noMove() || requests.contains(req.requestId()));
    }

    /** 이 요청이 바꿔도 되는 기록. */
    Slot slot(NextRequest req) {
        if (!isLate(req)) {
            return now;
        }
        if (!req.snapshotId().equals(late.snapshotId)) {
            late = new Slot(req.snapshotId());
        }
        return late;
    }

    /** 새로 물은 것이나 새 답이 살아 있는지. */
    boolean hasLive() {
        return now.asked != null || now.latest != null || late.asked != null || late.latest != null;
    }

    /** 살아 있는 질문을 꺼내고 이 요청이 바꿔도 되는 질문을 비운다. 새 화면 요청이면 옛 화면에 물은 것도 비운다. */
    Asked takeAsked(NextRequest req, String confirmId) {
        Slot slot = slot(req);
        Asked found = slot.asked;
        slot.asked = null;
        slot.changedSnapshot = null;
        slot.changedAmount = null;
        if (slot == now) {
            if (late.asked != null && late.asked.confirmId().equals(confirmId)) {
                found = late.asked;
            }
            late = new Slot(null);
        }
        return found != null && found.confirmId().equals(confirmId) ? found : null;
    }

    void answering(String requestId) {
        add(answers, requestId);
    }

    boolean wasAnswer(String requestId) {
        return answers.contains(requestId);
    }

    Answered answered(String requestId) {
        return byRequest.get(requestId);
    }

    Plain plain(String requestId) {
        return plain.get(requestId);
    }

    /** 그 화면에 마지막으로 준 확인 답. 없으면 null */
    Answered lastOn(String snapshotId) {
        Answered last = null;
        for (Answered x : byRequest.values()) {
            if (x.snapshotId().equals(snapshotId)) {
                last = x;
            }
        }
        return last;
    }

    void waited(NextRequest req) {
        waited.computeIfAbsent(req.snapshotId(), k -> new LinkedHashSet<>()).add(req.requestId());
        trim(waited);
    }

    void remember(NextRequest req, Answered a) {
        waitedOn(req).forEach(id -> byRequest.put(id, a));
        link(req.requestId(), a);
    }

    void remember(NextRequest req, Plain p) {
        waitedOn(req).forEach(id -> plain.put(id, p));
        plain.put(req.requestId(), p);
        trim(plain);
    }

    /** 앞서 준 답을 이 요청 번호로도 기억한다. */
    void link(String requestId, Answered a) {
        byRequest.put(requestId, a);
        trim(byRequest);
    }

    private Set<String> waitedOn(NextRequest req) {
        Set<String> ids = waited.remove(req.snapshotId());
        return ids == null ? Set.of() : ids;
    }

    private static void add(LinkedHashSet<String> set, String value) {
        set.add(value);
        if (set.size() > KEEP) {
            set.remove(set.iterator().next());
        }
    }

    private static void trim(LinkedHashMap<String, ?> map) {
        while (map.size() > KEEP) {
            map.remove(map.keySet().iterator().next());
        }
    }
}
