package com.dotori.guide.flow;

import com.dotori.guide.ai.AiClient;
import com.dotori.guide.ai.C2CallLog;
import com.dotori.guide.ai.InFlightJobs;
import com.dotori.guide.api.GuideDtos.Ask;
import com.dotori.guide.api.GuideDtos.Blocked;
import com.dotori.guide.api.GuideDtos.Element;
import com.dotori.guide.api.GuideDtos.NextApp;
import com.dotori.guide.api.GuideDtos.NextRequest;
import com.dotori.guide.api.GuideDtos.NextResponse;
import com.dotori.guide.api.GuideDtos.Scroll;
import com.dotori.guide.api.GuideDtos.Target;
import com.dotori.guide.api.GuideDtos.Timing;
import com.dotori.guide.api.SessionNotFoundException;
import com.dotori.guide.consent.ConsentReader;
import com.dotori.guide.safety.SensitiveScreen;
import com.dotori.guide.session.GuideSession;
import com.dotori.guide.session.GuideSession.Phase;
import com.dotori.guide.session.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * POST /v1/guide/next: 지금 화면에서 누를 칸 하나(C2 /ai/v1/pick).
 * 12/22: C2 history(최근 짚은 칸 3개, {@link PickHistory}) · step(커넥톰 없으면 other)을 채움.
 * 12/24: 예매 · 주문하기는 확인 뒤 짚기({@link ConfirmGate}, 기본 끔).
 * 12/18 범위: 커넥톰 · 이미지 · 학습 캐시는 아직 없음(AI만).
 * 12/23: 민감 화면({@link SensitiveScreen})이면 AI를 부르지 않고 STOP + SENSITIVE_SCREEN, 세션은 이어짐.
 */
@Service
public class NextFlow {

    private static final Logger log = LoggerFactory.getLogger(NextFlow.class);
    private static final int MAX_CANDIDATES = 150;
    private static final int MAX_INFO = 100;
    /** AI에 실제로 보낸 후보 번호를 결과에 붙여 두는 칸(서버 안에서만, 폰 · 로그로 안 나감). */
    static final String SENT_IDX = "_sentIdx";

    private final SessionStore store;
    private final InFlightJobs jobs;
    private final AiClient ai;
    private final ConsentReader consent;
    private final PickHistory history;
    private final NoConsentStop noConsent;
    private final ConfirmGate confirms;
    private final long retryAfterMs;
    private final double minConfidence;
    private final boolean holdMoneyButtons;
    private final boolean stopOnSensitiveScreen;
    /**
     * 돈이 걸리거나 되돌릴 수 없는 버튼 글자(C4 tap_policy.confirm_then_guide: 예매 · 주문하기 · 결제하기 · 송금 · 삭제).
     * 확인 뒤 짚기(C1 CONFIRM)를 만들기 전까지는 이런 버튼을 강조하지 않고 어르신이 직접 누르게 한다(12/22 우석님, 화면 313).
     * 띄어쓰기를 뺀 버튼 글자에 들어 있으면 해당. 「주문」은 「주문내역」과 겹쳐 「주문하기」 · 「주문」(글자 전체)만.
     */
    static final java.util.regex.Pattern MONEY_BUTTON = java.util.regex.Pattern.compile(
            "예매|결제|구매|송금|이체|주문하기|^주문$|삭제");
    /** C4 sensitive_screen_response.say. */
    static final String SENSITIVE_SAY = "여기부터는 직접 해 주세요. 다 하시면 이어서 도와드릴게요";
    static final String MONEY_SAY = "돈이 나가는 버튼이라 직접 눌러 주세요. 다음 화면도 직접 해 주세요";

    NextFlow(SessionStore store, InFlightJobs jobs, AiClient ai, ConsentReader consent, PickHistory history,
             NoConsentStop noConsent, ConfirmGate confirms,
             @Value("${dotori.ai.retry-after}") Duration retryAfter,
             @Value("${dotori.ai.min-confidence}") double minConfidence,
             @Value("${dotori.guide.hold-money-buttons:true}") boolean holdMoneyButtons,
             @Value("${dotori.guide.stop-on-sensitive-screen:true}") boolean stopOnSensitiveScreen) {
        this.store = store;
        this.jobs = jobs;
        this.ai = ai;
        this.consent = consent;
        this.history = history;
        this.noConsent = noConsent;
        this.confirms = confirms;
        this.retryAfterMs = retryAfter.toMillis();
        this.minConfidence = minConfidence;
        this.holdMoneyButtons = holdMoneyButtons;
        this.stopOnSensitiveScreen = stopOnSensitiveScreen;
    }

    public NextResponse handle(String accountId, String traceId, NextRequest req) {
        long t0 = System.nanoTime();
        String newSessionId = null;
        GuideSession s = store.find(req.sessionId(), accountId).filter(x -> !x.isEnded()).orElse(null);
        // 동의 끄면 AI를 부르지 않고 멈춤(안내 도중 끈 경우 · WAIT 재조회 포함, 팀장 12/21 · PLT-17).
        // 읽기 실패는 ConsentReader가 예외 → 503 SERVER_BUSY, 세션 그대로(C1 0.17.1)
        boolean allowed = consent.externalAiAllowed(accountId);
        if (s == null) {
            // 세션이 없어도 요청에 goal이 있으면 404 대신 새 세션으로 이어 감(C1 0.9.0 · SFR-030)
            if (req.goal() == null || req.goal().get("task") == null) {
                throw new SessionNotFoundException();
            }
            if (!allowed) {
                return stopNoConsent(req, null, t0);
            }
            s = store.create(accountId);
            Map<String, Object> goal = new LinkedHashMap<>();
            goal.put("package", req.app().packageName());
            goal.put("version", null);
            goal.put("task", req.goal().get("task"));
            goal.put("slots", req.goal().getOrDefault("slots", Map.of()));
            s.setGoal(goal);
            s.setPhase(Phase.GUIDING);
            store.save(s);
            newSessionId = s.getId();
        } else if (!allowed) {
            noConsent.end(s);
            return stopNoConsent(req, null, t0);
        }
        confirms.arrive(s, req);
        if (stopOnSensitiveScreen) {
            NextResponse held = sensitive(s, req, newSessionId, t0);
            if (held != null) {
                confirms.forgetAnswer(s, req);
                return held;
            }
        }
        // 할 일(task)이 없는 목표(앱 열기만 확인 중 · 할 일을 되묻는 중)도 후보를 AI에 보내지 않음(우진님 #39 12/23)
        // 시작 확인에 「아니요」 한 뒤 무엇을 바꿀지 듣는 중(IDLE)도 같음: 목표는 남아 있지만 아직 안내하기로 한 게 아님
        if (s.getGoal() == null || s.getGoal().get("task") == null || s.getPhase() == Phase.IDLE) {
            return rule(req, newSessionId, "PICK_BY_USER", "AI_UNSURE", "무엇을 할지 먼저 말씀해 주세요", t0);
        }
        // 「맞으세요?」에 답하기 전이면 무엇을 안내할지 아직 안 정해진 것이라 짚지 않음. 재조회도 같음(우진님 #58 12/28)
        if (s.getPhase() == Phase.CONFIRMING) {
            return rule(req, newSessionId, "PICK_BY_USER", "AI_UNSURE", "맞는지 먼저 대답해 주세요", t0);
        }
        // 앱을 되묻는 중(package 없음)이면 앱 이름을 알든 모르든 지금 화면의 앱으로 대신하지 않음. 목표는 그대로(우진님 #39 12/24)
        // 앱이 둘로 저장된 목표도 어느 앱인지 모르는 것이라 같음
        if (Goals.packageOf(s.getGoal()) == null || Goals.twoApps(s.getGoal())) {
            return rule(req, newSessionId, "PICK_BY_USER", "AI_UNSURE", "어떤 앱인지 먼저 말씀해 주세요", t0);
        }
        // 앱 · 할 일을 이미 알아도 그것을 되묻는 중이면 답을 듣기 전에 짚지 않음: 서버가 앞의 앱을 이어 두어 둘 다 차 있을 수 있음.
        // 날짜 등 다른 값을 되묻는 중은 그대로 안내함(우진님 #39 12/24)
        if (s.getPhase() == Phase.CLARIFYING && ("package".equals(s.getAsked()) || "task".equals(s.getAsked()))) {
            return rule(req, newSessionId, "PICK_BY_USER", "AI_UNSURE", "package".equals(s.getAsked())
                    ? "어떤 앱인지 먼저 말씀해 주세요" : "무엇을 할지 먼저 말씀해 주세요", t0);
        }

        // 목록 끝: 같은 화면 번호라 아래로 가면 앞의 scroll 답이 다시 나감. 기억한 답을 찾거나 AI를 부르기 전에 끝냄(C1 0.18.0 「긴 목록」).
        // 사람 이름을 찾던 목록이면 되묻는 것이 계약이지만 지금은 송금 안내가 없어 모두 직접 고르기
        if (req.noMove()) {
            // 같은 화면에 기억해 둔 「네」가 뒤의 재조회에서 다시 나가지 않게 함
            confirms.forgetAnswer(s, req);
            return rule(req, newSessionId, "PICK_BY_USER", "AI_UNSURE", "목록 끝까지 봤어요. 화면에서 직접 골라 주세요", t0);
        }

        // 예매 · 주문하기 확인의 「네 / 아니요」와 그 재전송은 AI를 부르지 않고 답함(C1 「확인 뒤 짚기 흐름」)
        NextResponse decided = confirms.before(s, req, newSessionId, t0);
        if (decided != null) {
            if ("GUIDE".equals(decided.status()) && decided.target() != null) {
                history.onScreen(s.getId(), req.snapshotId(), s.getPhase() == Phase.GUIDING);
                history.guided(s.getId(), req.snapshotId(), decided.target().text());
            }
            return decided;
        }

        String key = "pick:" + s.getId() + ":" + req.snapshotId();
        List<Map<String, Object>> candidates = candidates(req.screen().elements());
        if (req.waiting() && !confirms.staleAnswer(s, req)) {
            if (!jobs.exists(key)) {
                return giveUp(req, newSessionId, t0);
            }
        } else {
            // 새 화면이면 직전에 짚은 칸을 history에 1건 더함(재전송 · WAIT 재조회 · 되묻기 중은 기록 안 함)
            List<Map<String, Object>> past = history.onScreen(s.getId(), req.snapshotId(), s.getPhase() == Phase.GUIDING);
            if (candidates.isEmpty()) {
                return rule(req, newSessionId, "PICK_BY_USER", "AI_UNSURE", "누를 곳을 찾지 못했어요", t0);
            }
            Map<String, Object> input = pickInput(s, req, candidates, past, true);
            ArrayNode sent = JsonNodeFactory.instance.arrayNode();
            candidates.forEach(c -> sent.add((Integer) c.get("idx")));
            // 처음 보낸 후보를 결과에 붙여 둠: WAIT 뒤 다시 물어도 이 목록으로 검사(우진님 #31 리뷰)
            jobs.start(key, s.getId(), h -> withSent(ai.pick(input, h), sent), traceId);
        }

        InFlightJobs.Outcome out = jobs.await(key);
        if (out.pending()) {
            confirms.waited(s, req);
            return new NextResponse(req.requestId(), req.snapshotId(), newSessionId, "WAIT", null, null, "잠시만요",
                    "AI", null, null, "AI_TIMEOUT", retryAfterMs, null, null, null, timing(t0, 0));
        }
        if (out.error() != null) {
            log.info("pick give up session={} code={}", C2CallLog.hashJobId(s.getId()), out.error().code());
            NextResponse gaveUp = giveUp(req, newSessionId, t0);
            confirms.remember(s, req, gaveUp);
            return gaveUp;
        }
        NextResponse res = map(s, req, newSessionId, out.result(), req.screen().elements(), t0);
        if ("GUIDE".equals(res.status()) && res.target() != null) {
            history.guided(s.getId(), req.snapshotId(), res.target().text());
        }
        confirms.remember(s, req, res);
        return res;
    }

    /** 민감 화면이면 기다리라는 답, 결제 앱이 돌아가라고 하면 원래 앱 열기, 아니면 null. 화면 글자는 로그에 안 남김. */
    private NextResponse sensitive(GuideSession s, NextRequest req, String sid, long t0) {
        String front = req.app().packageName();
        List<Element> elements = req.screen().elements();
        String goalApp = Goals.packageOf(s.getGoal());
        if (goalApp != null && !goalApp.equals(front) && SensitiveScreen.saysReturnToApp(front, elements)) {
            return new NextResponse(req.requestId(), req.snapshotId(), sid, "OPEN_APP", null, null,
                    Goals.appName(goalApp) + "으로 돌아갈게요", "RULE", 1.0, null, null, null, null,
                    new NextApp(goalApp), null, timing(t0, 0));
        }
        SensitiveScreen.Kind kind = SensitiveScreen.detect(front, goalApp, elements).orElse(null);
        if (kind == null) {
            return null;
        }
        log.info("sensitive screen held session={} kind={}", C2CallLog.hashJobId(s.getId()), kind);
        return new NextResponse(req.requestId(), req.snapshotId(), sid, "STOP", null, null, SENSITIVE_SAY, "RULE",
                1.0, null, "SENSITIVE_SCREEN", null, null, null, null, timing(t0, 0), kind.name());
    }

    /**
     * 후보 = 누를 수 있는 칸 + 부모 번호(parentIdx)가 있는 글자 칸(C2 candidates).
     * C1 0.12.0: OCR 글자와 누를 수 없는 A11Y 글자 칸도 parentIdx로 누를 버튼을 가리킬 수 있음. 짚을 때는 부모로 바꿈.
     * 좌표는 AI 판단용으로만 넘기고 서버는 저장 · 로그 안 함.
     */
    private static List<Map<String, Object>> candidates(List<Element> elements) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Element e : elements) {
            if (!Boolean.TRUE.equals(e.clickable()) && e.parentIdx() == null) {
                continue;
            }
            if (list.size() == MAX_CANDIDATES) {
                break;
            }
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("idx", e.idx());
            c.put("text", e.safeText());
            c.put("desc", e.desc());
            c.put("role", e.role());
            c.put("selected", Boolean.TRUE.equals(e.selected()));
            c.put("editable", Boolean.TRUE.equals(e.editable()));
            c.put("enabled", e.enabled() == null || e.enabled());
            if (e.checked() != null) {
                c.put("checked", e.checked());
            }
            c.put("scrollable", Boolean.TRUE.equals(e.scrollable()));
            c.put("src", e.src());
            c.put("parent_idx", e.parentIdx());
            if (e.isPopup() != null) { // 앱이 팝업 안인지 모르면 칸을 뺌(C2 0.7.0)
                c.put("is_popup", e.isPopup());
            }
            c.put("rid", e.rid());
            c.put("cls", e.cls());
            if (e.bounds() != null && e.bounds().size() == 4) {
                c.put("bounds", e.bounds());
            }
            list.add(c);
        }
        return list;
    }

    private static Map<String, Object> pickInput(GuideSession s, NextRequest req, List<Map<String, Object>> candidates,
                                                 List<Map<String, Object>> past, boolean externalAi) {
        Map<String, Object> goal = new LinkedHashMap<>(s.getGoal());
        List<String> info = new ArrayList<>();
        for (Element e : req.screen().elements()) {
            String text = e.safeText();
            if (!Boolean.TRUE.equals(e.clickable()) && e.parentIdx() == null && text != null && !text.isBlank() && info.size() < MAX_INFO) {
                info.add(text);
            }
        }
        Map<String, Object> in = new HashMap<>();
        in.put("goal", goal);
        in.put("step", step());
        in.put("candidates", candidates);
        in.put("info", info);
        in.put("history", past);
        in.put("external_ai", externalAi);
        return in;
    }

    /**
     * C2 PickInput.step(search · cart · consent · payment · done · other · null 중 하나).
     * 커넥톰(MapCatalog)이 아직 없어 늘 other. 커넥톰이 들어오면 그 화면의 단계를 이 목록 안에서 골라 넣음
     * (화면 key 자체는 이 칸 값이 아님, C2 0.6.5).
     */
    static String step() {
        return "other";
    }

    private static JsonNode withSent(JsonNode out, ArrayNode sent) {
        if (out instanceof ObjectNode o) {
            ObjectNode copy = o.deepCopy();
            copy.set(SENT_IDX, sent);
            return copy;
        }
        return out;
    }

    private static Set<Integer> sentIdx(JsonNode out) {
        Set<Integer> set = new HashSet<>();
        out.path(SENT_IDX).forEach(n -> set.add(n.asInt()));
        return set;
    }

    /**
     * 고른 칸 → 짚을 칸(C1 0.12.0 parentIdx). OCR 글자는 부모가 있으면 늘 부모,
     * A11Y는 누를 수 없는 글자 칸일 때만 부모. 부모가 없거나 누를 수 없으면 null(강조 안 함).
     */
    static Element targetOf(List<Element> elements, Element picked) {
        if (picked == null) {
            return null;
        }
        boolean useParent = picked.parentIdx() != null
                && ("OCR".equals(picked.src()) || !Boolean.TRUE.equals(picked.clickable()));
        return useParent ? find(elements, picked.parentIdx()) : picked;
    }

    private NextResponse map(GuideSession s, NextRequest req, String sid, JsonNode out, List<Element> elements,
                             long t0) {
        long aiMs = out.path("meta").path("latency_ms").asLong(0);
        String say = out.path("say").isTextual() ? out.path("say").asText() : null;
        double confidence = out.path("confidence").asDouble(0);
        String action = out.path("action").asText();
        switch (action) {
            case "TAP" -> {
                // AI에 보낸 후보에 없는 번호는 받지 않음(후보 150개 상한 밖 · WAIT 뒤 화면 다름, 우진님 #31 리뷰)
                JsonNode pick = out.path("pick");
                if (!pick.isInt() || !sentIdx(out).contains(pick.asInt())) {
                    return pickByUser(req, sid, "AI_UNSURE", t0, aiMs);
                }
                Element picked = find(elements, pick);
                Element target = targetOf(elements, picked);
                // 서버도 AI 답을 다시 검사: 후보에 없는 번호 · 누를 수 없는 칸 · 확신 낮음이면 강조하지 않음
                if (target == null || !Boolean.TRUE.equals(target.clickable())
                        || Boolean.FALSE.equals(target.enabled()) || confidence < minConfidence) {
                    return pickByUser(req, sid, "AI_UNSURE", t0, aiMs);
                }
                // 예매 · 주문하기는 먼저 묻고 「네」 뒤에만 짚음(GUIDE_CONFIRM_MONEY_BUTTONS, 화면 313)
                NextResponse asking = confirms.ask(s, req, sid, picked, target, confidence, t0, aiMs);
                if (asking != null) {
                    return asking;
                }
                if (holdMoneyButtons && (isMoneyButton(picked) || isMoneyButton(target))) {
                    log.info("money button held session={}", C2CallLog.hashJobId(req.sessionId()));
                    return new NextResponse(req.requestId(), req.snapshotId(), sid, "PICK_BY_USER", null, null,
                            MONEY_SAY, "AI", null, null, "AI_UNSURE", null, null, null, null, timing(t0, aiMs));
                }
                int idx = target.idx();
                String expect = out.path("expect_next").isTextual() ? out.path("expect_next").asText() : null;
                return new NextResponse(req.requestId(), req.snapshotId(), sid, "GUIDE",
                        new Target(idx, picked.safeText() != null ? picked.safeText() : target.safeText()),
                        null, say, "AI", confidence, expect, null, null, null, null, null, timing(t0, aiMs));
            }
            case "SCROLL" -> {
                String dir = out.path("scroll").path("dir").asText();
                if (!"NEXT".equals(dir) && !"PREV".equals(dir)) {
                    return pickByUser(req, sid, "AI_UNSURE", t0, aiMs);
                }
                // 도토리가 밀지 않고 어르신이 직접 밀게(AUTO 빼기 [제안], PLT-50 ⑤)
                return new NextResponse(req.requestId(), req.snapshotId(), sid, "GUIDE", null, new Scroll(dir, "USER"),
                        say, "AI", confidence, null, null, null, null, null, null, timing(t0, aiMs));
            }
            case "WAIT" -> {
                return new NextResponse(req.requestId(), req.snapshotId(), sid, "WAIT", null, null, "잠시만요", "AI",
                        null, null, "LOADING", retryAfterMs, null, null, null, timing(t0, aiMs));
            }
            case "ASK" -> {
                JsonNode a = out.path("ask");
                if (!a.path("question").isTextual()) {
                    return pickByUser(req, sid, "AI_UNSURE", t0, aiMs);
                }
                List<String> options = new ArrayList<>();
                a.path("options").forEach(o -> options.add(o.asText()));
                String q = a.path("question").asText();
                return new NextResponse(req.requestId(), req.snapshotId(), sid, "ASK", null, null, q, "AI", null, null,
                        null, null, new Ask("QUESTION", q, options.isEmpty() ? null : options), null, null,
                        timing(t0, aiMs));
            }
            case "DONE" -> {
                return new NextResponse(req.requestId(), req.snapshotId(), sid, "DONE", null, null, say, "AI", null,
                        null, null, null, null, null, null, timing(t0, aiMs));
            }
            case "UNKNOWN" -> {
                JsonNode b = out.path("blocked");
                String reason = b.path("reason").asText("");
                // 결제 실패는 C4 payment_failed_response와 같은 ASK(C1 0.11.0 · 우진님 · 준우님 12/18)
                if ("payment_failed".equals(reason)) {
                    String q = "결제가 안 됐어요. 다시 해 볼까요?";
                    return new NextResponse(req.requestId(), req.snapshotId(), sid, "ASK", null, null, q, "AI", null,
                            null, null, null, new Ask("QUESTION", q, List.of("다시 하기", "그만하기")), null, null,
                            timing(t0, aiMs));
                }
                // 막힌 이유가 있을 때만 STOP + SCREEN_BLOCKED
                if (b.isObject() && !reason.isEmpty()
                        && b.path("message").isTextual()) {
                    String message = b.path("message").asText();
                    return new NextResponse(req.requestId(), req.snapshotId(), sid, "STOP", null, null, message, "AI",
                            null, null, "SCREEN_BLOCKED", null, null, null,
                            new Blocked(reason.toUpperCase(Locale.ROOT), message), timing(t0, aiMs));
                }
                return pickByUser(req, sid, "AI_UNSURE", t0, aiMs);
            }
            default -> {
                // PICK_BY_USER(좌석 · 열차 시간처럼 어르신이 골라야 함) 포함
                return pickByUser(req, sid, "AI_UNSURE", t0, aiMs);
            }
        }
    }

    static boolean isMoneyButton(Element e) {
        if (e == null) {
            return false;
        }
        for (String t : new String[] {e.text(), e.desc()}) {
            if (NextFlowRules.money(t)) {
                return true;
            }
        }
        return false;
    }

    private static Element find(List<Element> elements, JsonNode pick) {
        return pick.isInt() ? find(elements, pick.asInt()) : null;
    }

    private static Element find(List<Element> elements, int idx) {
        return elements.stream().filter(e -> e.idx() == idx).findFirst().orElse(null);
    }

    private NextResponse pickByUser(NextRequest req, String sid, String reason, long t0, long aiMs) {
        return new NextResponse(req.requestId(), req.snapshotId(), sid, "PICK_BY_USER", null, null,
                "화면에서 직접 골라 주세요", "AI", null, null, reason, null, null, null, null, timing(t0, aiMs));
    }

    private NextResponse giveUp(NextRequest req, String sid, long t0) {
        return new NextResponse(req.requestId(), req.snapshotId(), sid, "PICK_BY_USER", null, null,
                "화면에서 직접 골라 주세요", "AI", null, null, "AI_RETRY_EXHAUSTED", null, null, null, null,
                timing(t0, 0));
    }

    private static NextResponse stopNoConsent(NextRequest req, String sid, long t0) {
        return new NextResponse(req.requestId(), req.snapshotId(), sid, "STOP", null, null, NoConsentStop.SAY, "RULE",
                null, null, NoConsentStop.REASON, null, null, null, null, timing(t0, 0));
    }

    private static NextResponse rule(NextRequest req, String sid, String status, String reason, String say, long t0) {
        return new NextResponse(req.requestId(), req.snapshotId(), sid, status, null, null, say, "RULE", 1.0, null,
                reason, null, null, null, null, timing(t0, 0));
    }

    private static Timing timing(long t0, long aiMs) {
        return new Timing((System.nanoTime() - t0) / 1_000_000, aiMs);
    }
}
