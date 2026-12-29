package com.dotori.guide.flow;

import com.dotori.guide.ai.AiClient;
import com.dotori.guide.ai.C2CallLog;
import com.dotori.guide.ai.InFlightJobs;
import com.dotori.guide.api.BadRequestException;
import com.dotori.guide.api.GuideDtos.Ask;
import com.dotori.guide.api.GuideDtos.AppRef;
import com.dotori.guide.api.GuideDtos.IntentRequest;
import com.dotori.guide.api.GuideDtos.IntentResponse;
import com.dotori.guide.api.GuideDtos.Notice;
import com.dotori.guide.api.SessionNotFoundException;
import com.dotori.guide.consent.ConsentReader;
import com.dotori.guide.map.RegisteredApps;
import com.dotori.guide.session.GuideSession;
import com.dotori.guide.session.GuideSession.Phase;
import com.dotori.guide.session.RequestLedger;
import com.dotori.guide.session.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * POST /v1/guide/intent: 어르신 말 → 목표(C2 /ai/v1/intent) → 시작 전 확인 · 되묻기 · 범위 밖.
 * 버튼 대답(네 · 아니요)은 AI 없이 서버가 처리한다(C1).
 */
@Service
public class IntentFlow {

    private static final Logger log = LoggerFactory.getLogger(IntentFlow.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final List<String> YES_NO = List.of("YES", "NO");
    /** 시작 전 확인 중 말로 한 대답(띄어쓰기 · 문장 부호를 뺀 뒤 통째로 같을 때만). 그 밖의 말은 새 요청 */
    private static final java.util.Set<String> SPOKEN_YES = java.util.Set.of(
            "네", "예", "응", "어", "그래", "그래요", "맞아", "맞아요", "네맞아요", "맞습니다", "좋아", "좋아요", "네네", "네좋아요");
    private static final java.util.Set<String> SPOKEN_NO = java.util.Set.of(
            "아니", "아니요", "아니오", "아뇨", "아니에요", "틀려", "틀려요", "틀렸어요");

    static final String CLARIFY_LIMIT = "CLARIFY_LIMIT";
    /** 확인 중(CONFIRMING)의 asked 자리 표시: 안내 중 새로 말한 일이라 「네」면 앱을 열고, 「아니요」면 하던 안내로 돌아감. AI에는 안 보냄 */
    private static final String NEW_WHILE_GUIDING = "new_while_guiding";
    private final SessionStore store;
    private final InFlightJobs jobs;
    /**
     * 처음 요청에 온 설치 앱 목록을 그 AI 작업이 끝날 때까지 기억한다.
     * WAIT 뒤 다시 물을 때(stuck WAITING)는 목록이 안 와서, 그대로 쓰면 앱 후보를 못 거름(우진님 12/22 #33).
     */
    private final Map<String, List<String>> installedByJob = new ConcurrentHashMap<>();
    private final AiClient ai;
    private final ConsentReader consent;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final long retryAfterMs;
    private final int clarifyLimit;
    private final RegisteredApps apps;
    private final NoConsentStop noConsent;
    private final boolean stopOnTaskChange;
    private final boolean newAsksAppTaskOnly;
    private final boolean checkChanges;
    private final boolean appOpenRules;
    private final boolean keepGoalOnDecline;
    private final RequestLedger ledger;

    IntentFlow(SessionStore store, InFlightJobs jobs, AiClient ai, ConsentReader consent, ObjectMapper mapper,
               Clock clock, @Value("${dotori.ai.retry-after}") Duration retryAfter,
               @Value("${dotori.guide.clarify-limit:2}") int clarifyLimit, RegisteredApps apps,
               NoConsentStop noConsent,
               @Value("${dotori.guide.stop-on-task-change:true}") boolean stopOnTaskChange,
               @Value("${dotori.guide.new-asks-app-task-only:true}") boolean newAsksAppTaskOnly,
               @Value("${dotori.guide.check-changes:true}") boolean checkChanges,
               @Value("${dotori.guide.app-open-rules:true}") boolean appOpenRules,
               @Value("${dotori.guide.keep-goal-on-decline:true}") boolean keepGoalOnDecline,
               RequestLedger ledger) {
        this.store = store;
        this.jobs = jobs;
        this.ai = ai;
        this.consent = consent;
        this.mapper = mapper;
        this.clock = clock;
        this.retryAfterMs = retryAfter.toMillis();
        this.clarifyLimit = clarifyLimit;
        this.apps = apps;
        this.noConsent = noConsent;
        this.stopOnTaskChange = stopOnTaskChange;
        this.newAsksAppTaskOnly = newAsksAppTaskOnly;
        this.checkChanges = checkChanges;
        this.appOpenRules = appOpenRules;
        this.keepGoalOnDecline = keepGoalOnDecline;
        this.ledger = ledger;
    }

    public IntentResponse handle(String accountId, String traceId, IntentRequest req) {
        GuideSession s = openSession(accountId, req);
        // 이미 답한 요청이 늦게 다시 오면 그 답을 그대로(C1 「다시 보내기」). 세션 상태 · 되묻기 횟수 · AI 호출은 그대로 둔다
        Turn turn = new Turn(ledger.of(s.getId()), req);
        IntentResponse answered = turn.log.replay(req.requestId(), req.utteranceId(), req.waiting());
        if (answered != null) {
            return consent.externalAiAllowed(accountId) ? answered : stopNoConsent(s, req);
        }
        String key = "intent:" + s.getId() + ":" + req.utteranceId();

        if (req.waiting()) {
            // 기다리는 사이에 동의를 껐으면 결과를 쓰지 않고 멈춤
            if (!consent.externalAiAllowed(accountId)) {
                return stopNoConsent(s, req);
            }
            // WAIT 뒤 같은 발언의 결과를 다시 물음: 새 AI 호출을 만들지 않는다
            return jobs.exists(key) ? finish(s, req, key, turn) : turn.once(() -> giveUp(s, req));
        }
        if (req.input() == null) {
            throw new BadRequestException("input is required unless stuck is WAITING");
        }
        String type = req.input().type();
        if ("BUTTON".equals(type)) {
            String value = req.input().value();
            if (value == null || value.isBlank()) {
                throw new BadRequestException("BUTTON needs value");
            }
            if (s.getPhase() == Phase.CONFIRMING && ("YES".equals(value) || "NO".equals(value))) {
                return turn.once(() -> confirmAnswer(accountId, s, req, value));
            }
            // 되묻기의 고르기 버튼은 그 글자를 대답으로 C2에 넘긴다(C1 0.16.2 [안]). C2 options가 글자뿐이라
            // 서버 혼자 목표를 채울 수 없음. 넘기는 것만으로는 되묻기 횟수가 늘지 않고, AI가 또 되물을 때만 늘어난다
            return startAi(accountId, traceId, s, req, key, value, turn);
        }
        String text = req.input().text();
        if (text == null || text.isBlank()) {
            throw new BadRequestException("VOICE and TEXT need text");
        }
        if (s.getPhase() == Phase.CONFIRMING) {
            // 확인 중 말로 「네」 · 「아니요」만 하면 버튼과 같게(새 요청으로 보내지 않음, 통합 뒤 수정)
            String answer = spokenYesNo(text);
            if (answer != null) {
                return turn.once(() -> confirmAnswer(accountId, s, req, answer));
            }
        }
        return startAi(accountId, traceId, s, req, key, text, turn);
    }

    /** 이번 요청 하나. 답을 만들고 기록하는 일을 세션마다 한 번에 하나씩만 하게 한다. */
    private static final class Turn {
        private final RequestLedger.Turns log;
        private final IntentRequest req;
        /** 이 요청이 시작될 때 그 발언의 마지막 답. 끝낼 때 달라져 있으면 같은 요청이 먼저 처리된 것 */
        private final IntentResponse before;

        Turn(RequestLedger.Turns log, IntentRequest req) {
            this.log = log;
            this.req = req;
            this.before = log.lastOf(req.utteranceId());
        }

        IntentResponse once(Supplier<IntentResponse> work) {
            synchronized (log) {
                IntentResponse now = log.lastOf(req.utteranceId());
                if (now != null && now != before) {
                    return now.withRequestId(req.requestId());
                }
                IntentResponse r = work.get();
                log.record(r);
                return r;
            }
        }
    }

    private GuideSession openSession(String accountId, IntentRequest req) {
        if (req.sessionId() == null) {
            if (req.waiting()) {
                throw new BadRequestException("WAITING needs sessionId");
            }
            // 동의를 먼저 읽고 세션을 만든다: 읽기 실패(503)면 세션을 남기지 않아 같은 requestId로 다시 보내도
            // 세션이 하나만 생김(우진님 12/22 #33). 꺼져 있으면 지금처럼 세션을 만든 뒤 startAi에서 STOP
            consent.externalAiAllowed(accountId);
            return store.create(accountId);
        }
        return store.find(req.sessionId(), accountId)
                .filter(s -> !s.isEnded())
                .orElseThrow(SessionNotFoundException::new);
    }

    static String spokenYesNo(String text) {
        String t = text.replaceAll("[\\s.,!?~]", "");
        if (SPOKEN_YES.contains(t)) {
            return "YES";
        }
        return SPOKEN_NO.contains(t) ? "NO" : null;
    }

    private IntentResponse confirmAnswer(String accountId, GuideSession s, IntentRequest req, String value) {
        // 확인 질문 뒤에 동의를 껐을 수 있음: AI는 안 부르지만 앱을 열기 전에 다시 읽음(우진님 12/22 #33).
        // 꺼짐 = STOP NO_AI_CONSENT · 세션 끝, 읽기 실패 = ConsentReader 예외 → 503 SERVER_BUSY · 세션 그대로
        if (!consent.externalAiAllowed(accountId)) {
            return stopNoConsent(s, req);
        }
        Map<String, Object> before = s.getResumeGoal();
        boolean openNew = "YES".equals(value) && NEW_WHILE_GUIDING.equals(s.getAsked());
        s.setAsked(null);
        if (openNew) {
            // 안내 중 말한 새 일에 「네」: 하던 목표는 버리고 처음 요청처럼 앱을 엶
            s.setResumeGoal(null);
        } else if (before != null) {
            // 안내 중에 바꾼 목표의 확인: 앱을 다시 열지 않고 지금 화면에서 이어 감(통합 뒤 수정)
            s.setResumeGoal(null);
            s.setPhase(Phase.GUIDING);
            String say = "YES".equals(value) ? "바꾼 대로 이어서 안내할게요" : "그대로 이어서 안내할게요";
            if (!"YES".equals(value)) {
                s.setGoal(before);
            }
            store.save(s);
            return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "GUIDE", null, null,
                    null, null, Goals.toC1(s.getGoal()), say, null);
        }
        if ("YES".equals(value)) {
            String pkg = Goals.packageOf(s.getGoal());
            if (s.getGoal().get("task") == null) {
                // 앱 열기만(C2 0.7.0 task null): 안내할 일이 없으니 앱만 열고 목표를 비움. 세션은 두어 이어서 할 일을 말할 수 있음
                s.setPhase(Phase.IDLE);
                s.setGoal(null);
                store.save(s);
                return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "OPEN_APP", null, null,
                        null, new AppRef(pkg, null), null, Goals.openSay(pkg), null);
            }
            s.setPhase(Phase.GUIDING);
            store.save(s);
            return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "OPEN_APP", null, null,
                    null, new AppRef(pkg, null), Goals.toC1(s.getGoal()), Goals.openSay(pkg), null);
        }
        // 「아니요」면 같은 세션에서 무엇을 바꿀지 묻는다(AI 안 부름, C1 0.8.0). 들은 값은 그대로 둬서
        // 「부산으로」라고만 해도 도착역만 바뀐다(C1 예시 korail ok24, BUG-012). 앱만 열기(task null)는 지킬 값이 없음
        s.setPhase(Phase.IDLE);
        if (!keepGoalOnDecline || Goals.toC1(s.getGoal()) == null) {
            s.setGoal(null);
        }
        store.save(s);
        return askWhatToChange(s, req, null, "어떻게 바꿀까요?");
    }

    private static IntentResponse askWhatToChange(GuideSession s, IntentRequest req, List<Notice> notices, String say) {
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "ASK", notices, null,
                new Ask("QUESTION", "어떻게 바꿀까요?", null), null, Goals.toC1(s.getGoal()), say, null);
    }

    /** 시작 확인에 「아니요」 한 뒤 무엇을 바꿀지 듣는 중. 이때만 IDLE인데 목표가 있음. */
    private static boolean changing(GuideSession s) {
        return s.getPhase() == Phase.IDLE && s.getGoal() != null;
    }

    private IntentResponse startAi(String accountId, String traceId, GuideSession s, IntentRequest req,
                                   String key, String text, Turn turn) {
        // 동의 끄면 AI를 부르지 않고 멈춤(팀장 12/21 · PLT-17). 읽기 실패는 ConsentReader가 예외 → 503 SERVER_BUSY(C1 0.17.1). 확인 「네 · 아니요」처럼 AI가 필요 없는 말은 그대로
        if (!consent.externalAiAllowed(accountId)) {
            return stopNoConsent(s, req);
        }
        Map<String, Object> input = c2Input(s, text, true);
        List<Map<String, String>> installed = apps.toC2(req.installedApps());
        if (installed != null) {
            input.put("installed_apps", installed);
        }
        installedByJob.keySet().removeIf(k -> !jobs.exists(k));
        if (req.installedApps() != null) {
            installedByJob.put(key, new ArrayList<>(req.installedApps()));
        }
        jobs.start(key, s.getId(), h -> ai.intent(input, h), traceId);
        return finish(s, req, key, turn);
    }

    private IntentResponse stopNoConsent(GuideSession s, IntentRequest req) {
        noConsent.end(s);
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "STOP", null, null, null, null,
                null, NoConsentStop.SAY, NoConsentStop.REASON);
    }

    /** C2 IntentInput. 시작 전 확인 중에 말로 고치면 새 요청으로 본다(goal 없이 idle). */
    private Map<String, Object> c2Input(GuideSession s, String text, boolean externalAi) {
        Map<String, Object> in = new HashMap<>();
        in.put("text", text);
        in.put("today", LocalDate.now(clock.withZone(KST)).toString());
        switch (s.getPhase()) {
            case CLARIFYING -> {
                in.put("phase", "clarifying");
                in.put("goal", s.getGoal());
                in.put("asked", s.getAsked());
                in.put("step", null);
            }
            case GUIDING -> {
                in.put("phase", "guiding");
                in.put("goal", s.getGoal());
                in.put("asked", null);
                in.put("step", "other");
            }
            default -> {
                // 「어떻게 바꿀까요?」에 답하는 중이면 하던 목표를 고치는 말로 넘김: C2에서 바꾸기(modify)는 guiding에서만 됨
                boolean changing = changing(s);
                in.put("phase", changing ? "guiding" : "idle");
                in.put("goal", changing ? s.getGoal() : null);
                in.put("asked", null);
                in.put("step", changing ? "other" : null);
            }
        }
        in.put("external_ai", externalAi);
        return in;
    }

    private IntentResponse finish(GuideSession s, IntentRequest req, String key, Turn turn) {
        InFlightJobs.Outcome out = jobs.await(key);
        if (out.pending()) {
            IntentResponse wait = new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "WAIT", null,
                    retryAfterMs, null, null, null, "잠시만요", "AI_TIMEOUT");
            turn.log.record(wait);
            return wait;
        }
        List<String> remembered = installedByJob.remove(key);
        List<String> installed = req.installedApps() != null ? req.installedApps() : remembered;
        return turn.once(() -> answer(s, req, out, installed));
    }

    private IntentResponse answer(GuideSession s, IntentRequest req, InFlightJobs.Outcome out,
                                  List<String> installed) {
        if (out.error() != null) {
            log.info("intent give up session={} code={}", logId(s), out.error().code());
            return giveUp(s, req);
        }
        try {
            return map(s, req, out.result(), installed);
        } catch (InvalidAiOutput e) {
            // 서버도 AI 응답을 다시 검사한다. 못 넘으면 세션에 반영하지 않는다(C2)
            log.warn("intent output rejected session={} rule={}", logId(s), e.getMessage());
            return giveUp(s, req);
        }
    }

    private IntentResponse giveUp(GuideSession s, IntentRequest req) {
        String q = "다시 한 번 말씀해 주세요";
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "ASK", null, null,
                new Ask("QUESTION", q, null), null, null, q, "AI_RETRY_EXHAUSTED");
    }

    private IntentResponse map(GuideSession s, IntentRequest req, JsonNode out, List<String> installed) {
        String status = out.path("status").asText();
        // 그만하기면 goal은 null이어야 함(C2). 목표가 남은 답으로 하던 안내를 지우지 않음(우진님 #39 12/23)
        if ("cancel".equals(out.path("kind").asText()) && !out.path("goal").isNull()) {
            throw new InvalidAiOutput("cancel needs goal null");
        }
        List<Notice> notices = notices(out.path("notices"));
        return switch (status) {
            case "ready" -> ready(s, req, out, notices);
            case "clarify" -> clarify(s, req, out, notices, installed);
            case "out_of_scope" -> outOfScope(s, req, out, notices);
            default -> throw new InvalidAiOutput("unknown status");
        };
    }

    /** AI가 준 목표. 필수 칸이 빠졌거나 자료형이 다르면 쓰지 않음: 그대로 저장하면 뒤에서 500이 남(우진님 #39 재검토 12/23). */
    private Map<String, Object> aiGoal(JsonNode out) {
        JsonNode goal = out.path("goal");
        if (goal.isMissingNode() || goal.isNull()) {
            return null;
        }
        String wrong = Goals.wrongShape(goal);
        if (wrong != null) {
            throw new InvalidAiOutput("wrong shape: " + wrong);
        }
        return Goals.fromNode(mapper, goal);
    }

    private IntentResponse ready(GuideSession s, IntentRequest req, JsonNode out, List<Notice> notices) {
        if ("cancel".equals(out.path("kind").asText())) {
            s.setPhase(Phase.IDLE);
            s.setGoal(null);
            s.setResumeGoal(null);
            store.save(s);
            return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "DONE", nullIfEmpty(notices),
                    null, null, null, null, "알겠어요. 그만할게요", "USER_CANCELLED");
        }
        Map<String, Object> goal = aiGoal(out);
        String confirm = out.path("confirm").isTextual() ? out.path("confirm").asText() : null;
        // 필수값을 먼저 봄: 아래 앱 이름 · 앱 열기 처리는 세션을 끝내거나 저장하므로 틀린 답이 거기까지 가면 안 됨.
        // goal의 칸과 자료형은 aiGoal이 봄
        if (goal == null || confirm == null) {
            throw new InvalidAiOutput("ready needs goal, confirm");
        }
        // 할 일이 null이어도 되는 건 새 요청뿐. 목록 밖 앱 처리가 세션을 끝낼 수 있어 그보다 먼저 봄(우진님 #39 12/23)
        if (goal.get("task") == null && !"new".equals(out.path("kind").asText())) {
            throw new InvalidAiOutput("task null needs kind new");
        }
        if (appOpenRules && Goals.packageOf(goal) == null
                && goal.get("app_name") instanceof String name && !name.isBlank()) {
            return unsupportedAppName(s, req, name.strip(), notices);
        }
        // 할 일 없이 앱만 여는 새 요청(바꾸기 · 더하기는 위에서 막음)
        boolean openOnly = appOpenRules && goal.get("task") == null;
        if (Goals.packageOf(goal) == null || (goal.get("task") == null && !openOnly)) {
            throw new InvalidAiOutput("ready needs goal.package, goal.task");
        }
        // 앱만 되물었는데(asked = package) AI 답에서 할 일이 바뀌면 확인으로 넘기지 않음(12/22 실기기 시험 09-A:
        // 주문 취소 → 재주문). 목표를 비우고 다시 말해 달라고 함. 앱 이름만 채우는 건 그대로 확인으로
        if (stopOnTaskChange && s.getPhase() == Phase.CLARIFYING && "package".equals(s.getAsked())
                && s.getGoal() != null && s.getGoal().get("task") != null
                && !s.getGoal().get("task").equals(goal.get("task"))) {
            log.info("task changed while asking app session={}", logId(s));
            s.setPhase(Phase.IDLE);
            s.setGoal(null);
            s.setAsked(null);
            s.setClarifyCount(0);
            store.save(s);
            String q = "하실 일을 다시 말씀해 주세요";
            return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "ASK", nullIfEmpty(notices), null,
                    new Ask("QUESTION", q, null), null, null, q, null);
        }
        String kind = out.path("kind").asText();
        requireChangesMatch(s, goal, out);
        boolean sameApp = Goals.packageOf(goal).equals(Goals.packageOf(s.getGoal()));
        // 안내 중 같은 앱에서 바꾸기 · 더하기면 바꾸기 전 목표를 두고 확인만 받음(「네」 뒤 OPEN_APP으로 가지 않음)
        boolean editing = s.getPhase() == Phase.GUIDING && sameApp && ("modify".equals(kind) || "add".equals(kind));
        s.setResumeGoal(editing ? s.getGoal() : guidedGoal(s));
        s.setAsked(!editing && s.getResumeGoal() != null ? NEW_WHILE_GUIDING : null);
        s.setGoal(goal);
        s.setPhase(Phase.CONFIRMING);
        s.setClarifyCount(0);
        store.save(s);
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "ASK", nullIfEmpty(notices), null,
                new Ask("CONFIRM", confirm, YES_NO), null, Goals.toC1(goal), confirm, null);
    }

    /** 안내하던 목표. 새 일을 되묻거나 확인받는 동안 들고 있다가 「아니요」면 되돌림(BUG-012 · SFR-051). 안내 중이 아니었으면 null. */
    private Map<String, Object> guidedGoal(GuideSession s) {
        if (!keepGoalOnDecline) {
            return null;
        }
        return s.getPhase() == Phase.GUIDING ? s.getGoal() : s.getResumeGoal();
    }

    /**
     * AI가 적은 changes(칸 · op · 전 값 · 새 값)와 저장할 목표의 실제 차이가 같아야 함(C2 뜻 검사 S5, 우진님 #38 12/22 · 12/23).
     * 다르면 말하지 않은 값까지 바뀐 것일 수 있어 저장하지 않고 다시 말해 달라고 함. ready · clarify 둘 다 본다.
     * 바꾸기 · 더하기는 늘, 그 밖(되묻기 대답은 kind new)은 앱 · 할 일이 그대로일 때만: AI-02는 앱이나 할 일이 달라지면
     * changes를 비워 보내서, 그때까지 보면 「어느 앱에서 할까요?」에 한 정상 대답을 막게 됨.
     */
    private void requireChangesMatch(GuideSession s, Map<String, Object> goal, JsonNode out) {
        Map<String, Object> before = s.getGoal();
        if (!checkChanges || before == null || goal == null) {
            return;
        }
        String kind = out.path("kind").asText();
        boolean edit = "modify".equals(kind) || "add".equals(kind);
        boolean sentToAi = s.getPhase() == Phase.CLARIFYING || s.getPhase() == Phase.GUIDING
                || changing(s);
        boolean sameJob = Goals.sameApp(before, goal)
                && Objects.equals(before.get("task"), goal.get("task"));
        if (!edit && !(sentToAi && sameJob)) {
            return;
        }
        String wrong = GoalChanges.mismatch(mapper, Goals.slotsOf(before), Goals.slotsOf(goal), out.path("changes"));
        if (wrong != null) {
            throw new InvalidAiOutput(wrong);
        }
    }

    /** 되묻는 칸 = clarify.about + missing에서 앱 · 할 일을 뺀 것. */
    private static java.util.Set<String> askedSlots(JsonNode out, String about) {
        java.util.Set<String> asked = new java.util.TreeSet<>();
        asked.add(about);
        out.path("missing").forEach(m -> asked.add(m.asText()));
        asked.remove("package");
        asked.remove("task");
        return asked;
    }

    /** 「며칠로 바꿀까요?」라고 물으면서 날짜를 이미 바꿔 적은 답은 저장하지 않음(C2 S8). 어르신이 아직 말하지 않은 값임. */
    private void requireAskedKept(GuideSession s, Map<String, Object> goal, JsonNode out,
                                  java.util.Set<String> askedSlots) {
        Map<String, Object> before = s.getGoal();
        if (!checkChanges || before == null || goal == null) {
            return;
        }
        String kind = out.path("kind").asText();
        boolean edit = "modify".equals(kind) || "add".equals(kind);
        if (!edit && s.getPhase() != Phase.CLARIFYING) {
            return;
        }
        String wrong = GoalChanges.askedButChanged(mapper, Goals.slotsOf(before), Goals.slotsOf(goal),
                out.path("changes"), askedSlots, edit);
        if (wrong != null) {
            throw new InvalidAiOutput(wrong);
        }
    }

    private IntentResponse clarify(GuideSession s, IntentRequest req, JsonNode out, List<Notice> notices,
                                   List<String> installed) {
        JsonNode c = out.path("clarify");
        if (!c.isObject() || !c.path("about").isTextual() || !c.path("question").isTextual()) {
            throw new InvalidAiOutput("clarify needs about, question");
        }
        String about = c.path("about").asText();
        java.util.Set<String> askedSlots = askedSlots(out, about);
        // 새 요청에서 앱 · 할 일을 물으면서 missing에 날짜 · 인원 등을 같이 적으면 쓰지 않음(C2 0.6.8 S11, 우진님 #38 12/23).
        // about이 날짜 등이면 아래에서 묻지 않고 시작 확인으로 넘김
        if (newAsksAppTaskOnly && "new".equals(out.path("kind").asText())
                && ("package".equals(about) || "task".equals(about)) && !askedSlots.isEmpty()) {
            throw new InvalidAiOutput("new request missing has slots");
        }
        // 되묻는 중이면 이미 알아낸 앱 · 할 일 · 값을 AI가 비워 보내도 잃지 않음(우진님 #38 12/22)
        Map<String, Object> aiGoal = aiGoal(out);
        Map<String, Object> goal = s.getPhase() == Phase.CLARIFYING
                ? Goals.keepKnown(s.getGoal(), aiGoal, out.path("changes"),
                        stopOnTaskChange && "package".equals(s.getAsked()))
                : aiGoal;
        // AI 답은 aiGoal이 봤지만, 이어 붙인 목표도 저장하기 전에 다시 봄(우진님 #39 12/24)
        if (Goals.twoApps(goal)) {
            throw new InvalidAiOutput("merged goal has package and app_name");
        }
        // 횟수를 세거나 저장하기 전에 본다: 도착역을 바꾸다 되묻는 사이 날짜까지 바뀌면 쓰지 않음(우진님 #38 12/23)
        requireChangesMatch(s, goal, out);
        requireAskedKept(s, goal, out, askedSlots);
        // 새 요청에서는 앱 · 할 일만 되묻고, 말하지 않은 값(날짜 · 인원 · 출발역)은 화면에서 고름(C2 0.6.7 S11 · 우진님 #30).
        // AI가 그런 값을 되물어도 어르신께 전하지 않고, 앱 · 할 일이 있으면 바로 시작 확인으로
        if (newAsksAppTaskOnly && "new".equals(out.path("kind").asText())
                && !"package".equals(about) && !"task".equals(about)) {
            return startWithoutAsking(s, req, goal, notices, about);
        }
        int count = s.getClarifyCount();
        if (ledger.of(s.getId()).firstCount(req.utteranceId())) {
            count++;
        }
        s.setClarifyCount(count);
        List<String> raw = new ArrayList<>();
        c.path("options").forEach(o -> {
            // 글자 없는 버튼은 누를 수 없어 뺌. 남는 게 없으면 고를 거리가 없는 것(우진님 #38 12/23)
            if (o.isTextual() && !o.asText().isBlank()) {
                raw.add(o.asText());
            }
        });
        List<String> options = "package".equals(about)
                ? apps.appOptions(raw, installed) : (raw.isEmpty() ? null : raw);
        s.setResumeGoal(guidedGoal(s));
        if (count > clarifyLimit) {
            return overLimit(s, req, goal, notices, about, options, count);
        }
        s.setGoal(goal);
        s.setPhase(Phase.CLARIFYING);
        s.setAsked(about);
        store.save(s);
        String q = c.path("question").asText();
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "ASK", nullIfEmpty(notices), null,
                new Ask("QUESTION", q, options), null, Goals.toC1(goal), q, null);
    }

    /**
     * 되묻기 2번을 넘음(C1 0.17.4 · C4 clarify_limit · 회의 2-01). 이미 알아낸 앱 · 할 일은 그대로 둔다.
     * 처음 넘을 때 고를 거리가 있으면 버튼만 보여 주고, 없거나 버튼 대답 뒤에도 모호하면 「잘 알아듣지 못했어요」로 세션을 끝낸다.
     */
    private IntentResponse overLimit(GuideSession s, IntentRequest req, Map<String, Object> goal,
                                     List<Notice> notices, String about, List<String> options, int count) {
        if (count == clarifyLimit + 1 && options != null && !options.isEmpty()) {
            s.setGoal(goal);
            s.setPhase(Phase.CLARIFYING);
            s.setAsked(about);
            store.save(s);
            String q = "눌러서 골라 주세요";
            return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "ASK", nullIfEmpty(notices),
                    null, new Ask("QUESTION", q, options), null, Goals.toC1(goal), q, CLARIFY_LIMIT);
        }
        log.info("clarify limit stop session={} count={}", logId(s), count);
        noConsent.end(s, CLARIFY_LIMIT);
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "STOP", nullIfEmpty(notices),
                null, null, null, null, "잘 알아듣지 못했어요. 처음부터 다시 말씀해 주세요", CLARIFY_LIMIT);
    }

    /** 새 요청인데 AI가 앱 · 할 일 밖의 값을 되물음: 묻지 않고 시작 확인으로. 앱 · 할 일이 없으면 AI 답을 쓰지 않음. */
    private IntentResponse startWithoutAsking(GuideSession s, IntentRequest req, Map<String, Object> goal,
                                              List<Notice> notices, String about) {
        if (goal == null || Goals.packageOf(goal) == null || goal.get("task") == null) {
            throw new InvalidAiOutput("new request asks " + about + " without package/task");
        }
        log.info("new request asked slot, skipped session={}", logId(s));
        String confirm = Goals.appName(Goals.packageOf(goal)) + "에서 안내할게요. 말씀 안 하신 건 화면에서 골라 주세요. 맞으세요?";
        s.setResumeGoal(guidedGoal(s));
        s.setAsked(s.getResumeGoal() != null ? NEW_WHILE_GUIDING : null);
        s.setGoal(goal);
        s.setPhase(Phase.CONFIRMING);
        s.setClarifyCount(0);
        store.save(s);
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "ASK", nullIfEmpty(notices), null,
                new Ask("CONFIRM", confirm, YES_NO), null, Goals.toC1(goal), confirm, null);
    }

    /**
     * 지원 앱 목록 밖의 앱 이름(C2 0.7.0 goal.app_name). 폰에 이름을 넘기는 C1 칸이 아직 없어 지원 안 하는 앱으로 답한다.
     * 안내 중이면 알리고 하던 안내를 이어 감.
     */
    private IntentResponse unsupportedAppName(GuideSession s, IntentRequest req, String name, List<Notice> notices) {
        String message = "「" + name + "」 앱은 아직 도와드릴 수 없어요";
        if (s.getPhase() == Phase.GUIDING && s.getGoal() != null) {
            List<Notice> all = new ArrayList<>(notices);
            all.add(new Notice("UNSUPPORTED_APP", message));
            return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "GUIDE", all, null,
                    null, null, Goals.toC1(s.getGoal()), message, null);
        }
        return stopOutOfScope(s, req, notices, message);
    }

    /** STOP + OUT_OF_SCOPE로 답하고 세션도 끝냄. 앱이 뒤이어 end를 보내면 alreadyEnded. */
    private IntentResponse stopOutOfScope(GuideSession s, IntentRequest req, List<Notice> notices, String message) {
        noConsent.end(s, "OUT_OF_SCOPE");
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "STOP", nullIfEmpty(notices),
                null, null, null, null, message, "OUT_OF_SCOPE");
    }

    /** 범위 밖은 이번 말만 처리하지 않는 것. 하던 안내는 끝내지 않는다(C2 표). */
    private IntentResponse outOfScope(GuideSession s, IntentRequest req, JsonNode out, List<Notice> notices) {
        JsonNode oos = out.path("out_of_scope");
        String message = oos.path("message").asText("그건 아직 도와드릴 수 없어요.");
        if (s.getGoal() == null) {
            return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "STOP", nullIfEmpty(notices),
                    null, null, null, null, message, "OUT_OF_SCOPE");
        }
        // 되묻는 중인데 그 일을 할 앱이 폰에 없음: 다시 물어도 고를 앱이 없어 끝냄(C2 0.7.0 no_installed_app · SFR-055)
        if (appOpenRules && s.getPhase() == Phase.CLARIFYING
                && "no_installed_app".equals(oos.path("reason").asText())) {
            return stopOutOfScope(s, req, notices, message);
        }
        List<Notice> all = new ArrayList<>(notices);
        all.add(new Notice(upper(oos.path("reason").asText("unsupported_task")), message));
        if (s.getPhase() == Phase.CLARIFYING) {
            String q = "아까 여쭌 것에 답해 주세요";
            return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "ASK", all, null,
                    new Ask("QUESTION", q, null), null, Goals.toC1(s.getGoal()), message, null);
        }
        if (changing(s)) {
            return askWhatToChange(s, req, all, message);
        }
        // 안내 중: 알리고 이어 감. 폰은 지금 화면으로 next
        return new IntentResponse(s.getId(), req.requestId(), req.utteranceId(), "GUIDE", all, null,
                null, null, Goals.toC1(s.getGoal()), message, null);
    }

    /** 로그에는 세션 번호 원문 대신 가린 값(#37과 같은 기준). */
    private static String logId(GuideSession s) {
        return C2CallLog.hashJobId(s.getId());
    }

    private static List<Notice> notices(JsonNode arr) {
        List<Notice> list = new ArrayList<>();
        if (arr.isArray()) {
            for (JsonNode n : arr) {
                if (list.size() == 5) {
                    break;
                }
                list.add(new Notice(upper(n.path("reason").asText()), n.path("message").asText()));
            }
        }
        return list;
    }

    private static List<Notice> nullIfEmpty(List<Notice> list) {
        return list.isEmpty() ? null : list;
    }

    private static String upper(String s) {
        return s.toUpperCase(java.util.Locale.ROOT);
    }

    static final class InvalidAiOutput extends RuntimeException {
        InvalidAiOutput(String rule) {
            super(rule);
        }
    }
}
