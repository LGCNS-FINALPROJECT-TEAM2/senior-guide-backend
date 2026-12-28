package com.dotori.guide.flow;

import com.dotori.guide.ai.C2CallLog;
import com.dotori.guide.api.GuideDtos.Confirm;
import com.dotori.guide.api.GuideDtos.Confirmation;
import com.dotori.guide.api.GuideDtos.Element;
import com.dotori.guide.api.GuideDtos.NextRequest;
import com.dotori.guide.api.GuideDtos.NextResponse;
import com.dotori.guide.api.GuideDtos.Target;
import com.dotori.guide.api.GuideDtos.Timing;
import com.dotori.guide.safety.ConfirmRules;
import com.dotori.guide.session.GuideSession;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 확인 뒤 짚기(C1 「확인 뒤 짚기 흐름」 · 화면 313): 예매 · 주문하기는 먼저 묻고, 「네」 + 화면이 그대로일 때만 짚는다.
 * 「네」가 오면 AI를 부르지 않고 물었을 때와 지금 화면을 바로 대조한다. 다르면 「네」를 버리고 지금 화면을 처음부터 본다.
 *
 * <p>물어본 기록은 메모리에만 둔다(PickHistory와 같이 서버 한 대 기준). 서버가 다시 뜨면 다시 묻는다.
 */
@Component
class ConfirmGate {

    private static final Logger log = LoggerFactory.getLogger(ConfirmGate.class);
    private static final Duration IDLE_TTL = Duration.ofMinutes(30);
    /** 다시 보낸 요청에 같은 답을 주려고 기억하는 답 · 요청 번호 수(세션마다). 늦게 온 옛 「네」도 알아보게 넉넉히. */
    private static final int KEEP = 64;
    static final String SUB = "「네」 하시면 버튼을 짚어 드려요. 누르는 건 어르신이에요";
    static final String DECLINED_SAY = "알겠어요. 누르지 않을게요";

    private final boolean enabled;
    private final Duration ttl;
    private final long retryAfterMs;
    private final Clock clock;
    private final Map<String, State> bySession = new ConcurrentHashMap<>();

    ConfirmGate(@Value("${dotori.guide.confirm-money-buttons:false}") boolean enabled,
                @Value("${dotori.guide.confirm-ttl:2m}") Duration ttl,
                @Value("${dotori.ai.retry-after}") Duration retryAfter, Clock clock) {
        this.enabled = enabled;
        this.ttl = ttl;
        this.retryAfterMs = retryAfter.toMillis();
        this.clock = clock;
    }

    /** 물었을 때 기억하는 것. 같은 값이 아니면 「네」를 쓰지 않는다. */
    private record Asked(String confirmId, Instant expiresAt, String app, Map<String, Object> goal, String label,
                         String role, String amount, String fingerprint) {
    }

    /**
     * app · fingerprint는 WAIT 재조회 때 화면이 그대로인지 봄.
     * guided = 「네」로 짚은 버튼(짚은 답이 아니면 null). 다시 짚기 전에 그 버튼이 그대로인지 봄.
     */
    private record Answered(String snapshotId, Map<String, Object> goal, Instant expiresAt, String app,
                            String fingerprint, Asked guided, NextResponse response) {
    }

    private static final class State {
        Asked asked;
        /** 「네」를 버리게 한 화면. 이 화면에서 다시 물으면 reason CONFIRM_CHANGED. */
        String changedSnapshot;
        String changedAmount;
        /** 가장 최근에 준 답. 그 뒤 새 요청이 오거나 재조회에서 못 쓰게 되면 null이라 옛 「네」가 살아나지 않는다. */
        Answered latest;
        final LinkedHashMap<String, Answered> byRequest = new LinkedHashMap<>();
        /** 「네 / 아니요」를 실었던 요청 번호. 짚지 못하고 끝난 대답도 다시 온 것인지 알아봄. */
        final LinkedHashSet<String> answers = new LinkedHashSet<>();
        volatile Instant touched;
    }

    /** AI에 묻기 전: 다시 보낸 요청 · WAIT 재조회 · 「네 / 아니요」면 그 답. 평소처럼 진행할 요청이면 null. */
    NextResponse before(GuideSession s, NextRequest req, String sid, long t0) {
        if (!enabled) {
            return null;
        }
        State st = state(s.getId());
        synchronized (st) {
            NextResponse again = replay(st, s, req);
            if (again != null) {
                return again;
            }
            NextResponse late = lateResend(st, req, sid, t0);
            if (late != null) {
                return late;
            }
            // 재조회에서 한 번 못 쓰게 된 답은 버린다. 버튼 · 화면이 원래대로 돌아와도 옛 「네」가 살아나지 않음(우진님 #55 12/28)
            st.latest = null;
            if (req.waiting()) {
                return null;
            }
            Asked asked = st.asked;
            st.asked = null;
            st.changedSnapshot = null;
            st.changedAmount = null;
            Confirmation c = req.confirmation();
            if (c == null) {
                return null;
            }
            st.answers.add(req.requestId());
            if (st.answers.size() > KEEP) {
                st.answers.remove(st.answers.iterator().next());
            }
            if (!c.yes()) {
                // 번호가 만료됐어도 「아니요」는 그대로 받음(다시 묻지 않음)
                return remember(st, s, req, clock.instant().plus(ttl), null,
                        new NextResponse(req.requestId(), req.snapshotId(), sid, "STOP", null,
                        null, DECLINED_SAY, "RULE", 1.0, null, "USER_DECLINED", null, null, null, null,
                        timing(t0, 0)));
            }
            if (asked == null || !asked.confirmId().equals(c.confirmId())
                    || !clock.instant().isBefore(asked.expiresAt())) {
                return null;
            }
            Element button = sameButton(asked, s, req);
            if (button == null) {
                log.info("confirm changed session={}", C2CallLog.hashJobId(s.getId()));
                st.changedSnapshot = req.snapshotId();
                st.changedAmount = asked.amount();
                return null;
            }
            String text = shown(button);
            // 유효 시간은 처음 물은 때부터. 「네」가 시간을 늘리지 않음
            return remember(st, s, req, asked.expiresAt(), asked,
                    new NextResponse(req.requestId(), req.snapshotId(), sid, "GUIDE",
                    new Target(NextFlow.targetOf(req.screen().elements(), button).idx(), text), null,
                    "'" + text + "'를 누르세요", "RULE", 1.0, null, null, null, null, null, null, timing(t0, 0))
                    .confirmed(asked.confirmId()));
        }
    }

    /**
     * 물었거나 「네 / 아니요」에 답한 화면을 다시 묻는데(WAIT 재조회) 그 답을 더 쓸 수 없는지(유효 시간 지남 · 화면이나 목표,
     * 버튼이 바뀜 · 그 뒤에 다른 요청이 있었음).
     * 그러면 대답을 버리고 처음부터 물어야 하므로 재조회라도 새로 판단한다(C1 0.18.0). before()가 null일 때만 부른다.
     */
    boolean staleAnswer(GuideSession s, NextRequest req) {
        if (!enabled || !req.waiting()) {
            return false;
        }
        State st = state(s.getId());
        synchronized (st) {
            return lastOn(st, req.snapshotId()) != null;
        }
    }

    /** AI가 고른 칸이 먼저 물을 버튼이면 CONFIRM, 아니면 null. */
    NextResponse ask(GuideSession s, NextRequest req, String sid, Element picked, Element target, double confidence,
                     long t0, long aiMs) {
        if (!enabled) {
            return null;
        }
        Element button = ConfirmRules.kindOf(picked).isPresent() ? picked : target;
        ConfirmRules.Kind kind = ConfirmRules.kindOf(button).orElse(null);
        if (kind == null) {
            return null;
        }
        List<Element> elements = req.screen().elements();
        State st = state(s.getId());
        synchronized (st) {
            // 같은 요청이 동시에 두 번 와도 확인 번호는 하나만
            NextResponse again = replay(st, s, req);
            if (again != null) {
                return again;
            }
            String amount = ConfirmRules.amountOf(button, elements);
            Asked asked = new Asked("cf_" + UUID.randomUUID(), clock.instant().plus(ttl), req.app().packageName(),
                    goalOf(s), ConfirmRules.label(button), button.role(), amount, ConfirmRules.fingerprint(elements));
            boolean changed = req.snapshotId().equals(st.changedSnapshot);
            String lead = !changed ? "" : amount != null && st.changedAmount != null && !amount.equals(st.changedAmount)
                    ? "금액이 바뀌었어요. " : "화면이 바뀌어서 다시 여쭤볼게요. ";
            st.asked = asked;
            return remember(st, s, req, asked.expiresAt(), null,
                    new NextResponse(req.requestId(), req.snapshotId(), sid, "CONFIRM",
                    new Target(target.idx(), shown(button)), null, null, "AI", confidence, null,
                    changed ? "CONFIRM_CHANGED" : null, null, null, null, null, timing(t0, aiMs))
                    .asking(new Confirm(asked.confirmId(), lead + question(kind, shown(button), amount), kind.name(),
                            amount, ttl.toMillis()), SUB));
        }
    }

    /** 결제 · 로그인 같은 민감 화면을 보았으면 그 전의 답을 재조회에 다시 쓰지 않는다. */
    void forgetAnswer(String sessionId) {
        State st = bySession.get(sessionId);
        if (st != null) {
            synchronized (st) {
                st.latest = null;
            }
        }
    }

    /** 안내가 끝나면 버린다. */
    void clear(String sessionId) {
        bySession.remove(sessionId);
    }

    /** 물었던 버튼이 지금 화면에 하나만 있고 모두 그대로면 그 칸, 아니면 null. */
    private static Element sameButton(Asked asked, GuideSession s, NextRequest req) {
        List<Element> elements = req.screen().elements();
        if (!asked.app().equals(req.app().packageName()) || !asked.goal().equals(goalOf(s))
                || !asked.fingerprint().equals(ConfirmRules.fingerprint(elements))) {
            return null;
        }
        Element found = null;
        Integer foundTarget = null;
        for (Element e : elements) {
            if (!asked.label().equals(ConfirmRules.label(e)) || !Objects.equals(asked.role(), e.role())) {
                continue;
            }
            Element target = NextFlow.targetOf(elements, e);
            if (target == null || !Boolean.TRUE.equals(target.clickable())
                    || Boolean.FALSE.equals(target.enabled())) {
                continue;
            }
            if (foundTarget != null && !foundTarget.equals(target.idx())) {
                return null;
            }
            found = e;
            foundTarget = target.idx();
        }
        return found != null && Objects.equals(asked.amount(), ConfirmRules.amountOf(found, elements)) ? found : null;
    }

    private static String question(ConfirmRules.Kind kind, String label, String amount) {
        return switch (kind) {
            case BOOK -> label + " 버튼이에요. 누르면 예약이 완료돼요. 다음 화면은 직접 해 주세요. 누를까요?";
            case ORDER -> (amount == null ? "" : amount + " ") + "주문하기 버튼이에요. "
                    + "누르면 결제 화면이고, 거기서는 직접 해 주세요. 누를까요?";
        };
    }

    /** 같은 requestId면 같은 답(「네」로 짚은 답은 가장 최근 답일 때만). WAIT 재조회면 가장 최근에 준 답일 때만 그 답(대답을 두 번 받지 않음). */
    private NextResponse replay(State st, GuideSession s, NextRequest req) {
        Answered a = st.byRequest.get(req.requestId());
        if (a == null && req.waiting()) {
            a = lastOn(st, req.snapshotId());
            if (a != null && !(a == st.latest && a.app().equals(req.app().packageName())
                    && a.fingerprint().equals(ConfirmRules.fingerprint(req.screen().elements())))) {
                return null;
            }
        }
        boolean usable = a != null && a.snapshotId().equals(req.snapshotId()) && a.goal().equals(goalOf(s))
                && clock.instant().isBefore(a.expiresAt()) && (a.guided() == null || a == st.latest && stillThere(a, s, req));
        return usable ? a.response().forRequest(req.requestId()) : null;
    }

    /**
     * 이미 답한 요청이 같은 번호로 늦게 다시 온 것인지(우진님 #55 12/28). 새로 물은 확인 번호와 최근 답은 건드리지 않고 AI도 안 부른다.
     * 짚었던 「네」가 못 쓰게 됐거나 그 뒤 새로 물었으면 강조 없이 WAIT + CONFIRM_CHANGED: 앱이 WAITING으로 다시 물으면 새로 판단한다.
     * 옛 질문 · 「아니요」는 짚지 않는 답이라 그대로 다시 준다. replay()가 null일 때만 부른다.
     */
    private NextResponse lateResend(State st, NextRequest req, String sid, long t0) {
        Answered a = st.byRequest.get(req.requestId());
        if (a != null && a.guided() == null) {
            return a != st.latest && a.snapshotId().equals(req.snapshotId()) ? a.response() : null;
        }
        Confirmation c = req.confirmation();
        // 그 대답을 받은 뒤에 새로 물었거나(asked) 새 대답에 답한 것(latest)이 있음. 대답을 받을 때 둘 다 비우므로 있으면 더 새것
        boolean askedAnew = c != null && st.answers.contains(req.requestId())
                && (st.asked != null || st.latest != null);
        if (a == null && !askedAnew) {
            return null;
        }
        if (a != null && a == st.latest) {
            st.latest = null;
        }
        return new NextResponse(req.requestId(), req.snapshotId(), sid, "WAIT", null, null, "잠시만요", "RULE", null,
                null, "CONFIRM_CHANGED", retryAfterMs, null, null, null, timing(t0, 0));
    }

    /** 「네」로 짚은 버튼이 켜진 채 같은 번호로 그대로 있는지. */
    private static boolean stillThere(Answered a, GuideSession s, NextRequest req) {
        Element button = sameButton(a.guided(), s, req);
        return button != null && Objects.equals(a.response().target().idx(),
                NextFlow.targetOf(req.screen().elements(), button).idx());
    }

    private static Answered lastOn(State st, String snapshotId) {
        Answered last = null;
        for (Answered x : st.byRequest.values()) {
            if (x.snapshotId().equals(snapshotId)) {
                last = x;
            }
        }
        return last;
    }

    private NextResponse remember(State st, GuideSession s, NextRequest req, Instant expiresAt, Asked guided,
                                  NextResponse res) {
        st.latest = new Answered(req.snapshotId(), goalOf(s), expiresAt, req.app().packageName(),
                ConfirmRules.fingerprint(req.screen().elements()), guided, res);
        st.byRequest.put(req.requestId(), st.latest);
        if (st.byRequest.size() > KEEP) {
            st.byRequest.remove(st.byRequest.keySet().iterator().next());
        }
        return res;
    }

    private State state(String sessionId) {
        Instant now = clock.instant();
        Instant cut = now.minus(IDLE_TTL);
        bySession.entrySet().removeIf(e -> e.getValue().touched != null && e.getValue().touched.isBefore(cut));
        State st = bySession.computeIfAbsent(sessionId, k -> new State());
        st.touched = now;
        return st;
    }

    private static Map<String, Object> goalOf(GuideSession s) {
        return s.getGoal() == null ? Map.of() : new LinkedHashMap<>(s.getGoal());
    }

    private static String shown(Element e) {
        return e.text() != null && !e.text().isBlank() ? e.text() : e.desc();
    }

    private static Timing timing(long t0, long aiMs) {
        return new Timing((System.nanoTime() - t0) / 1_000_000, aiMs);
    }
}
