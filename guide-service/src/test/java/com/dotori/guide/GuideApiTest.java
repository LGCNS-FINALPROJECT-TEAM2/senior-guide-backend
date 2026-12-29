package com.dotori.guide;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 계약 C1 0.11.0 예시(코레일 ok02 · ok03 · ok04 · ok09)를 그대로 보내고, C2 0.6.0 예시를 돌려주는 가짜 AI로
 * 응답이 계약 예시와 같은지 본다. DB는 진짜 PostgreSQL 17(내장, Docker 없이), 출입증은 시험마다 새 열쇠.
 */
@SpringBootTest(properties = {
        "dotori.ai.wait-budget=1s",
        "dotori.ai.job-deadline=4s",
        "dotori.ai.retry-after=3s"
})
@AutoConfigureMockMvc
class GuideApiTest {

    static final String ACCOUNT = "acc_test_1";
    static final String NO_CONSENT_ACCOUNT = "acc_test_2";

    static final EmbeddedPostgres PG = startPostgres();

    static EmbeddedPostgres startPostgres() {
        try {
            EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
            try (var c = pg.getPostgresDatabase().getConnection(); var st = c.createStatement();
                 InputStream in = GuideApiTest.class.getResourceAsStream("/db/test-account.sql")) {
                st.execute(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            return pg;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static final WireMockServer AI = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        AI.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> PG.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("dotori.auth.jwt-public-key", TestTokens::publicKeyBase64);
        r.add("dotori.ai.intent-base-url", AI::baseUrl);
        r.add("dotori.ai.pick-base-url", AI::baseUrl);
    }

    @AfterAll
    static void stopAi() throws IOException {
        AI.stop();
        PG.close();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @BeforeEach
    void resetAi() {
        AI.resetAll();
    }

    // ---------- 코레일 한 바퀴: 말 → 시작 전 확인 → 네 → 앱 열기 → 짚기 → 끝 ----------

    @Test
    void korailFlowMatchesContractExamples() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        stubAi("/ai/v1/pick", tap(), 0);

        // ok02: 말 → ASK CONFIRM
        JsonNode r1 = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        JsonNode e1 = c1("ok02-intent-voice.response");
        String sid = r1.path("sessionId").asText();
        assertThat(sid).startsWith("gs_");
        assertThat(r1.path("status").asText()).isEqualTo(e1.path("status").asText());
        assertThat(r1.path("ask")).isEqualTo(e1.path("ask"));
        assertThat(r1.path("goal")).isEqualTo(e1.path("goal"));
        // C1 예시의 say는 C2 confirm에서 나올 수 없는 짧은 문장이라 비교하지 않음(계약 예시 사이 차이, 확인 필요)
        assertThat(r1.path("say").asText()).isNotBlank();
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/intent"))
                .withHeader("X-Attempt", equalTo("1"))
                .withHeader("X-Job-Id", equalTo("intent:" + sid + ":utt_0001"))
                .withRequestBody(matchingJsonPath("$.phase", equalTo("idle")))
                .withRequestBody(matchingJsonPath("$.external_ai", equalTo("true"))));

        // ok03: 네 → OPEN_APP (AI 안 부름)
        JsonNode r2 = call("/v1/guide/intent", withSession(c1("ok03-intent-yes.request"), sid), ACCOUNT, 200);
        JsonNode e2 = withSession(c1("ok03-intent-yes.response"), sid);
        assertThat(r2).isEqualTo(e2);
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).hasSize(1);

        // ok04: 화면 → GUIDE 「출발」
        JsonNode r3 = call("/v1/guide/next", withSession(c1("ok04-next-ai.request"), sid), ACCOUNT, 200);
        JsonNode e3 = c1("ok04-next-ai.response");
        // confidence는 강조 기준 0.9에 맞춰 가짜 AI가 0.92를 돌려줌(계약 예시 0.86은 contract-1224 세션이 고침)
        for (String f : new String[] {"requestId", "snapshotId", "status", "target", "say", "source", "expectNext"}) {
            assertThat(r3.path(f)).as(f).isEqualTo(e3.path(f));
        }
        assertThat(r3.path("confidence").asDouble()).isEqualTo(0.92);
        assertThat(r3.path("timing").path("aiMs").asLong()).isEqualTo(2140);
        assertThat(r3.has("sessionId")).isFalse();
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/pick"))
                .withRequestBody(matchingJsonPath("$.goal.task", equalTo("book_ticket")))
                .withRequestBody(matchingJsonPath("$.candidates[0].idx")));

        // ok09: 끝 → DONE, 두 번째는 alreadyEnded
        JsonNode r4 = call("/v1/guide/end", withSession(c1("ok09-end.request"), sid), ACCOUNT, 200);
        assertThat(r4).isEqualTo(withSession(c1("ok09-end.response"), sid));
        JsonNode r5 = call("/v1/guide/end", withSession(c1("ok09-end.request"), sid), ACCOUNT, 200);
        assertThat(r5.path("alreadyEnded").asBoolean()).isTrue();

        // 끝난 세션에 말하면 404
        JsonNode r6 = call("/v1/guide/intent", withSession(c1("ok02-intent-voice.request"), sid), ACCOUNT, 404);
        assertThat(r6.path("error").path("code").asText()).isEqualTo("SESSION_NOT_FOUND");
    }

    // ---------- 8초 WAIT: AI가 늦으면 「잠시만요」, 다시 물으면 같은 작업의 결과 ----------

    @Test
    void slowAiGivesWaitThenSameJobResult() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 1500);

        JsonNode r1 = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r1.path("status").asText()).isEqualTo("WAIT");
        assertThat(r1.path("reason").asText()).isEqualTo("AI_TIMEOUT");
        assertThat(r1.path("retryAfterMs").asLong()).isEqualTo(3000);

        ObjectNode again = mapper.createObjectNode();
        again.put("sessionId", r1.path("sessionId").asText());
        again.put("requestId", "6f0d2c1e-0001-b");
        again.put("utteranceId", "utt_0001");
        again.put("stuck", "WAITING");
        JsonNode r2 = call("/v1/guide/intent", again, ACCOUNT, 200);
        assertThat(r2.path("status").asText()).isEqualTo("ASK");
        assertThat(r2.path("ask").path("type").asText()).isEqualTo("CONFIRM");
        // 다시 물어도 AI는 한 번만 불림
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).hasSize(1);
    }

    @Test
    void aiPastDeadlineGivesUp() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 6000);

        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        ObjectNode again = mapper.createObjectNode();
        again.put("sessionId", r.path("sessionId").asText());
        again.put("utteranceId", "utt_0001");
        again.put("stuck", "WAITING");
        for (int i = 0; i < 6 && "WAIT".equals(r.path("status").asText()); i++) {
            again.put("requestId", "retry-" + i);
            r = call("/v1/guide/intent", again, ACCOUNT, 200);
        }
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
    }

    // ---------- 다시 하기: 일시적 실패는 같은 작업 번호로 1번만 ----------

    @Test
    void transientAiErrorRetriesOnceWithSameJob() throws Exception {
        AI.stubFor(post(urlEqualTo("/ai/v1/intent")).inScenario("retry").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(502).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":\"UPSTREAM_UNAVAILABLE\",\"message\":\"x\",\"retryable\":true}}"))
                .willSetStateTo("second"));
        AI.stubFor(post(urlEqualTo("/ai/v1/intent")).inScenario("retry").whenScenarioStateIs("second")
                .willReturn(json(c2("ok01-intent-new"), 0)));

        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        var calls = AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")));
        assertThat(calls).hasSize(2);
        assertThat(calls.get(1).getHeader("X-Attempt")).isEqualTo("2");
        assertThat(calls.get(1).getHeader("X-Job-Id")).isEqualTo(calls.get(0).getHeader("X-Job-Id"));
        assertThat(calls.get(1).getHeader("X-Request-Id")).isNotEqualTo(calls.get(0).getHeader("X-Request-Id"));
    }

    // ---------- 범위 밖 · 동의 · 서버 검사 ----------

    @Test
    void outOfScopeAtIdleStops() throws Exception {
        stubAi("/ai/v1/intent", c2("ok06-intent-out-of-scope"), 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("STOP");
        assertThat(r.path("reason").asText()).isEqualTo("OUT_OF_SCOPE");
    }

    @Test
    void noConsentRowStopsWithoutAi() throws Exception {
        // 동의 행이 없으면 AI를 부르지 않고 STOP + NO_AI_CONSENT(팀장 12/21 · PLT-17, 12/22 전에는 external_ai=false로 이어 감)
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), NO_CONSENT_ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("STOP");
        assertThat(r.path("reason").asText()).isEqualTo("NO_AI_CONSENT");
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).isEmpty();
    }

    @Test
    void pickOutsideCandidatesIsNotHighlighted() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        ObjectNode bad = tap();
        bad.put("pick", 999);
        stubAi("/ai/v1/pick", bad, 0);

        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        call("/v1/guide/intent", withSession(c1("ok03-intent-yes.request"), sid), ACCOUNT, 200);
        JsonNode r = call("/v1/guide/next", withSession(c1("ok04-next-ai.request"), sid), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(r.has("target")).isFalse();
    }

    @Test
    void otherAccountCannotUseSession() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        JsonNode r = call("/v1/guide/intent", withSession(c1("ok03-intent-yes.request"), sid), NO_CONSENT_ACCOUNT, 404);
        assertThat(r.path("error").path("code").asText()).isEqualTo("SESSION_NOT_FOUND");
    }

    // ---------- 12/18 통합 뒤 수정 ----------

    private String startGuiding() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        call("/v1/guide/intent", withSession(c1("ok03-intent-yes.request"), sid), ACCOUNT, 200);
        return sid;
    }

    private JsonNode voice(String sid, String text, String n) throws IOException {
        ObjectNode req = (ObjectNode) withSession(c1("ok02-intent-voice.request"), sid);
        req.put("requestId", "6f0d2c1e-01" + n);
        req.put("utteranceId", "utt_01" + n);
        ((ObjectNode) req.path("input")).put("text", text);
        return req;
    }

    @Test
    void paymentFailedBecomesAsk() throws Exception {
        String sid = startGuiding();
        ObjectNode pick = tap();
        pick.put("action", "UNKNOWN");
        pick.putNull("pick");
        pick.putObject("blocked").put("reason", "payment_failed").put("message", "결제가 안 됐어요");
        stubAi("/ai/v1/pick", pick, 0);
        JsonNode r = call("/v1/guide/next", withSession(c1("ok04-next-ai.request"), sid), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("ask").path("text").asText()).isEqualTo("결제가 안 됐어요. 다시 해 볼까요?");
        assertThat(r.path("ask").path("options").toString()).isEqualTo("[\"다시 하기\",\"그만하기\"]");
        assertThat(r.has("blocked")).isFalse();
    }

    @Test
    void spokenYesDuringConfirmOpensAppWithoutAi() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        JsonNode r = call("/v1/guide/intent", voice(sid, "네.", "01"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("OPEN_APP");
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).hasSize(1);
    }

    @Test
    void modifyWithUnlistedChangeIsRejected() throws Exception {
        // 「도착지만 부산으로」인데 날짜도 바뀌고 changes엔 도착역만: 쓰지 않고 다시 말해 달라고 함(우진님 3.5.2.2 12/22)
        String sid = startGuiding();
        ObjectNode modify = (ObjectNode) c2("ok01-intent-new");
        modify.put("kind", "modify");
        ((ObjectNode) modify.path("goal").path("slots")).put("arrival", "부산").put("date", "2026-12-30");
        modify.putArray("changes").addObject().put("slot", "arrival").put("op", "set").put("value", "부산")
                .put("before", "대전");
        modify.put("confirm", "도착역을 부산으로 바꿀까요?");
        stubAi("/ai/v1/intent", modify, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "도착지만 부산으로 바꿔 줘", "02"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
    }

    @Test
    void changeWhileGuidingKeepsGuidingWithoutReopeningApp() throws Exception {
        String sid = startGuiding();
        ObjectNode modify = (ObjectNode) c2("ok01-intent-new");
        modify.put("kind", "modify");
        ((ObjectNode) modify.path("goal").path("slots")).put("arrival", "부산");
        modify.putArray("changes").addObject().put("slot", "arrival").put("op", "set").put("value", "부산")
                .put("before", "대전");
        modify.put("confirm", "도착역을 부산으로 바꿀까요?");
        stubAi("/ai/v1/intent", modify, 0);
        JsonNode ask = call("/v1/guide/intent", voice(sid, "부산으로 바꿔 줘", "02"), ACCOUNT, 200);
        assertThat(ask.path("ask").path("type").asText()).isEqualTo("CONFIRM");

        // 「아니요」면 바꾸기 전 목표로 이어 감
        JsonNode no = call("/v1/guide/intent", voice(sid, "아니요", "03"), ACCOUNT, 200);
        assertThat(no.path("status").asText()).isEqualTo("GUIDE");
        assertThat(no.path("goal").path("slots").path("arrival").asText()).isEqualTo("대전");

        // 다시 바꾸고 「네」면 앱을 다시 열지 않고 GUIDE
        call("/v1/guide/intent", voice(sid, "부산으로 바꿔 줘", "04"), ACCOUNT, 200);
        JsonNode yes = call("/v1/guide/intent", voice(sid, "네", "05"), ACCOUNT, 200);
        assertThat(yes.path("status").asText()).isEqualTo("GUIDE");
        assertThat(yes.path("goal").path("slots").path("arrival").asText()).isEqualTo("부산");
    }

    // ---------- 확인에 「아니요」 해도 들은 값을 지키기(BUG-012 · SFR-018 · SFR-019 · SFR-051) ----------

    /** 도착역만 부산으로 바꾼 AI 답. */
    private ObjectNode toBusan() throws IOException {
        ObjectNode modify = (ObjectNode) c2("ok01-intent-new");
        modify.put("kind", "modify");
        ((ObjectNode) modify.path("goal").path("slots")).put("arrival", "부산");
        modify.putArray("changes").addObject().put("slot", "arrival").put("op", "set").put("value", "부산")
                .put("before", "대전");
        modify.put("confirm", "도착역을 부산으로 바꿀까요?");
        return modify;
    }

    /** 안내 중 새로 말한 일(다른 할 일)의 AI 답. */
    private ObjectNode newJob() throws IOException {
        ObjectNode other = (ObjectNode) c2("ok01-intent-new");
        ((ObjectNode) other.path("goal")).put("task", "check_ticket").putObject("slots");
        other.put("confirm", "코레일톡에서 표를 확인할까요?");
        return other;
    }

    /** 첫 요청 → 「맞으세요?」 → 「아니요」까지. */
    private String declineFirst() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        JsonNode first = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        String sid = first.path("sessionId").asText();
        JsonNode no = call("/v1/guide/intent", voice(sid, "아니요", "50"), ACCOUNT, 200);
        assertThat(no.path("status").asText()).isEqualTo("ASK");
        assertThat(no.path("ask").path("type").asText()).isEqualTo("QUESTION");
        assertThat(no.path("goal")).as("들은 값 그대로(C1 예시 korail ok24)").isEqualTo(first.path("goal"));
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).as("AI 안 부름").hasSize(1);
        return sid;
    }

    @Test
    void afterNoOnlyTheNewValueChanges() throws Exception {
        String sid = declineFirst();
        JsonNode before = goalInDb(sid);
        stubAi("/ai/v1/intent", toBusan(), 0);
        JsonNode ask = call("/v1/guide/intent", voice(sid, "부산으로", "51"), ACCOUNT, 200);
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/intent"))
                .withRequestBody(matchingJsonPath("$.phase", equalTo("guiding")))
                .withRequestBody(matchingJsonPath("$.step", equalTo("other")))
                .withRequestBody(matchingJsonPath("$.goal.slots.arrival", equalTo("대전"))));
        assertThat(ask.path("ask").path("type").asText()).isEqualTo("CONFIRM");
        ObjectNode expected = before.deepCopy();
        ((ObjectNode) expected.path("slots")).put("arrival", "부산");
        assertThat(goalInDb(sid)).as("도착역만 바뀜").isEqualTo(expected);

        // 아직 앱을 안 열었으니 「네」면 앱을 엶
        JsonNode yes = call("/v1/guide/intent", voice(sid, "네", "52"), ACCOUNT, 200);
        assertThat(yes.path("status").asText()).isEqualTo("OPEN_APP");
        assertThat(yes.path("goal").path("slots").path("arrival").asText()).isEqualTo("부산");
    }

    @Test
    void afterNoTwiceStillKeepsValues() throws Exception {
        String sid = declineFirst();
        stubAi("/ai/v1/intent", toBusan(), 0);
        call("/v1/guide/intent", voice(sid, "부산으로", "51"), ACCOUNT, 200);
        JsonNode no = call("/v1/guide/intent", voice(sid, "아니요", "53"), ACCOUNT, 200);
        assertThat(no.path("status").asText()).isEqualTo("ASK");
        assertThat(no.path("goal").path("slots").path("arrival").asText()).isEqualTo("부산");
    }

    /** 도착역만 말했는데 AI가 날짜까지 바꿔 보내면 쓰지 않음. */
    @Test
    void afterNoUnsaidChangeIsRejected() throws Exception {
        String sid = declineFirst();
        JsonNode before = goalInDb(sid);
        ObjectNode wrong = toBusan();
        ((ObjectNode) wrong.path("goal").path("slots")).put("date", "2026-12-30");
        stubAi("/ai/v1/intent", wrong, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "부산으로", "51"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(goalInDb(sid)).isEqualTo(before);
    }

    /** 무엇을 바꿀지 듣는 동안 화면이 와도 짚지 않고 AI도 안 부름. */
    @Test
    void nextAfterNoDoesNotPick() throws Exception {
        String sid = declineFirst();
        stubAi("/ai/v1/pick", tap(), 0);
        JsonNode r = call("/v1/guide/next", withSession(c1("ok04-next-ai.request"), sid), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    /** 「맞으세요?」에 아직 답하지 않았으면 화면이 와도, 재조회(WAITING)여도 짚지 않고 AI도 안 부름(우진님 #58 12/28). */
    @Test
    void nextBeforeAnswerDoesNotPick() throws Exception {
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        String first = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        assertHeldUntilAnswer(first);
        call("/v1/guide/intent", voice(first, "아니요", "50"), ACCOUNT, 200);
        stubAi("/ai/v1/intent", toBusan(), 0);
        call("/v1/guide/intent", voice(first, "부산으로", "51"), ACCOUNT, 200);
        assertHeldUntilAnswer(first);
    }

    /** 안내 중 새로 말한 일 · 바꾸기도 답하기 전에는 같음. 「아니요」 하면 하던 안내로 다시 짚음. */
    @Test
    void nextBeforeAnswerWhileGuidingDoesNotPick() throws Exception {
        for (ObjectNode asked : new ObjectNode[] {newJob(), toBusan()}) {
            String sid = startGuiding();
            stubAi("/ai/v1/intent", asked, 0);
            call("/v1/guide/intent", voice(sid, "표 확인해 줘", "56"), ACCOUNT, 200);
            assertHeldUntilAnswer(sid);
            call("/v1/guide/intent", voice(sid, "아니요", "57"), ACCOUNT, 200);
            JsonNode again = call("/v1/guide/next", withSession(c1("ok04-next-ai.request"), sid), ACCOUNT, 200);
            assertThat(again.path("status").asText()).isEqualTo("GUIDE");
            AI.resetAll();
        }
    }

    private void assertHeldUntilAnswer(String sid) throws Exception {
        stubAi("/ai/v1/pick", tap(), 0);
        ObjectNode next = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        for (boolean waiting : new boolean[] {false, true}) {
            if (waiting) {
                next.put("stuck", "WAITING");
            }
            JsonNode r = call("/v1/guide/next", next, ACCOUNT, 200);
            assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
            assertThat(r.path("target").isObject()).isFalse();
        }
        assertThat(phaseInDb(sid)).as("확인은 그대로 기다림").isEqualTo("CONFIRMING");
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    /** 그때 범위 밖 말을 하면 안내를 시작하지 않고 다시 물음. 값은 그대로. */
    @Test
    void outOfScopeAfterNoAsksAgain() throws Exception {
        String sid = declineFirst();
        stubAi("/ai/v1/intent", c2("ok06-intent-out-of-scope"), 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "화면 밝게 해 줘", "54"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("notices")).isNotEmpty();
        assertThat(r.path("goal").path("slots").path("arrival").asText()).isEqualTo("대전");
        assertThat(phaseInDb(sid)).isEqualTo("IDLE");
    }

    @Test
    void cancelAfterNoClearsGoal() throws Exception {
        String sid = declineFirst();
        stubAi("/ai/v1/intent", c2("ok05-intent-cancel"), 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "그만할래", "55"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("DONE");
        assertThat(goalInDbOrNull(sid)).isNull();
    }

    /** 안내 중 새 일을 말하고 「아니요」 → 하던 안내가 이어짐. */
    @Test
    void decliningNewJobReturnsToGuiding() throws Exception {
        String sid = startGuiding();
        JsonNode before = goalInDb(sid);
        stubAi("/ai/v1/intent", newJob(), 0);
        JsonNode ask = call("/v1/guide/intent", voice(sid, "표 확인해 줘", "56"), ACCOUNT, 200);
        assertThat(ask.path("ask").path("type").asText()).isEqualTo("CONFIRM");
        JsonNode no = call("/v1/guide/intent", voice(sid, "아니요", "57"), ACCOUNT, 200);
        assertThat(no.path("status").asText()).isEqualTo("GUIDE");
        assertThat(goalInDb(sid)).isEqualTo(before);
        assertThat(phaseInDb(sid)).isEqualTo("GUIDING");
    }

    /** 새 일에 「네」면 전처럼 앱을 엶. 그 뒤에는 옛 목표로 돌아가지 않음. */
    @Test
    void acceptingNewJobOpensApp() throws Exception {
        String sid = startGuiding();
        stubAi("/ai/v1/intent", newJob(), 0);
        call("/v1/guide/intent", voice(sid, "표 확인해 줘", "56"), ACCOUNT, 200);
        JsonNode yes = call("/v1/guide/intent", voice(sid, "네", "57"), ACCOUNT, 200);
        assertThat(yes.path("status").asText()).isEqualTo("OPEN_APP");
        assertThat(goalInDb(sid).path("task").asText()).isEqualTo("check_ticket");
        assertThat(sql("select resume_goal::text from guide.guide_session where id = '" + sid + "'")).isNull();
    }

    /** 새 일을 되묻는 단계를 거친 뒤 「아니요」 해도 하던 안내로 돌아옴. */
    @Test
    void decliningNewJobAfterClarifyReturnsToGuiding() throws Exception {
        String sid = startGuiding();
        JsonNode before = goalInDb(sid);
        ObjectNode which = appClarifyWithOptions("코레일톡");
        ((ObjectNode) which.path("goal")).put("task", "check_ticket").putObject("slots");
        stubAi("/ai/v1/intent", which, 0);
        assertThat(call("/v1/guide/intent", voice(sid, "표 확인해 줘", "58"), ACCOUNT, 200)
                .path("ask").path("type").asText()).isEqualTo("QUESTION");
        stubAi("/ai/v1/intent", newJob(), 0);
        assertThat(call("/v1/guide/intent", voice(sid, "코레일톡", "59"), ACCOUNT, 200)
                .path("ask").path("type").asText()).isEqualTo("CONFIRM");
        JsonNode no = call("/v1/guide/intent", voice(sid, "아니요", "60"), ACCOUNT, 200);
        assertThat(no.path("status").asText()).isEqualTo("GUIDE");
        assertThat(goalInDb(sid)).isEqualTo(before);
    }

    private String goalInDbOrNull(String sid) throws Exception {
        return sql("select goal::text from guide.guide_session where id = '" + sid + "'");
    }

    @Test
    void askingForAppSendsNoGoalWithoutPackage() throws Exception {
        ObjectNode clarify = (ObjectNode) c2("ok01-intent-new");
        clarify.put("status", "clarify");
        ((ObjectNode) clarify.path("goal")).putNull("package");
        ((ObjectNode) clarify.path("goal")).putNull("task");
        clarify.putArray("missing").add("package");
        clarify.putObject("clarify").put("about", "package").put("question", "어느 앱에서 할까요?");
        clarify.putNull("confirm");
        stubAi("/ai/v1/intent", clarify, 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.has("goal")).isFalse();
    }

    /** 앱을 되묻는 AI 답(고를 거리 options 포함). */
    private ObjectNode appClarifyWithOptions(String... options) throws IOException {
        ObjectNode clarify = (ObjectNode) c2("ok01-intent-new");
        clarify.put("status", "clarify");
        ((ObjectNode) clarify.path("goal")).putNull("package");
        ((ObjectNode) clarify.path("goal")).putNull("task");
        clarify.putArray("missing").add("package");
        ObjectNode c = clarify.putObject("clarify").put("about", "package").put("question", "어느 앱에서 할까요?");
        var arr = c.putArray("options");
        for (String o : options) {
            arr.add(o);
        }
        clarify.putNull("confirm");
        return clarify;
    }

    @Test
    void clarifyTwiceThenButtonsThenStop() throws Exception {
        // 되묻기는 말로 2번(C1 0.17.4 · 회의 2-01). 세 번째로 모호하면 버튼만, 버튼 대답도 모호하면 STOP 세션 끝
        stubAi("/ai/v1/intent", appClarifyWithOptions("코레일톡"), 0);
        JsonNode first = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(first.path("status").asText()).isEqualTo("ASK");
        assertThat(first.path("reason").isMissingNode() || first.path("reason").isNull()).isTrue();
        String sid = first.path("sessionId").asText();

        JsonNode second = call("/v1/guide/intent", voice(sid, "글쎄요", "11"), ACCOUNT, 200);
        assertThat(second.path("status").asText()).isEqualTo("ASK");
        assertThat(second.path("ask").path("text").asText()).isEqualTo("어느 앱에서 할까요?");

        JsonNode third = call("/v1/guide/intent", voice(sid, "모르겠어요", "12"), ACCOUNT, 200);
        assertThat(third.path("status").asText()).isEqualTo("ASK");
        assertThat(third.path("reason").asText()).isEqualTo("CLARIFY_LIMIT");
        assertThat(third.path("ask").path("options").get(0).asText()).isEqualTo("코레일톡");

        ObjectNode button = (ObjectNode) voice(sid, "", "13");
        button.putObject("input").put("type", "BUTTON").put("value", "코레일톡");
        JsonNode fourth = call("/v1/guide/intent", button, ACCOUNT, 200);
        assertThat(fourth.path("status").asText()).isEqualTo("STOP");
        assertThat(fourth.path("reason").asText()).isEqualTo("CLARIFY_LIMIT");
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/intent"))
                .withRequestBody(matchingJsonPath("$.text", equalTo("코레일톡")))
                .withRequestBody(matchingJsonPath("$.phase", equalTo("clarifying"))));
        // 세션이 끝나 같은 세션으로 다시 말하면 404
        call("/v1/guide/intent", voice(sid, "코레일톡", "14"), ACCOUNT, 404);
    }

    @Test
    void overLimitWithoutOptionsStops() throws Exception {
        stubAi("/ai/v1/intent", appClarifyWithOptions(), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        call("/v1/guide/intent", voice(sid, "글쎄요", "11"), ACCOUNT, 200);
        JsonNode third = call("/v1/guide/intent", voice(sid, "모르겠어요", "12"), ACCOUNT, 200);
        assertThat(third.path("status").asText()).isEqualTo("STOP");
        assertThat(third.path("reason").asText()).isEqualTo("CLARIFY_LIMIT");
        assertThat(third.path("say").asText()).startsWith("잘 알아듣지 못했어요");
    }

    @Test
    void resentUtteranceIsNotCountedTwice() throws Exception {
        // 같은 발언을 다시 보내도(네트워크 재전송) 되묻기 횟수는 한 번만 셈(C4 clarify_limit.counts)
        stubAi("/ai/v1/intent", appClarifyWithOptions(), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        JsonNode a = call("/v1/guide/intent", voice(sid, "글쎄요", "11"), ACCOUNT, 200);
        JsonNode again = call("/v1/guide/intent", voice(sid, "글쎄요", "11"), ACCOUNT, 200);
        assertThat(a.path("status").asText()).isEqualTo("ASK");
        assertThat(again.path("status").asText()).isEqualTo("ASK");
        assertThat(again.path("reason").isMissingNode() || again.path("reason").isNull()).isTrue();
    }

    // ---------- 우진님 #38 리뷰(12/22) ----------

    /** 확인 문장과 changes는 울산인데 목표는 다른 값 등: 어르신께 묻지 않고 하던 목표를 그대로 둔다. */
    @ParameterizedTest
    @CsvSource({"부산,set,울산,대전,1", "울산,set,울산,서울,1", "울산,add,울산,대전,1", "울산,set,울산,대전,2"})
    void modifyWhoseChangesDifferFromGoalKeepsOldGoal(String goal, String op, String value, String before, int times)
            throws Exception {
        String sid = startGuiding();
        ObjectNode modify = (ObjectNode) c2("ok01-intent-new");
        modify.put("kind", "modify");
        ((ObjectNode) modify.path("goal").path("slots")).put("arrival", goal);
        var changes = modify.putArray("changes");
        for (int i = 0; i < times; i++) {
            changes.addObject().put("slot", "arrival").put("op", op).put("value", value).put("before", before);
        }
        modify.put("confirm", "도착역을 울산으로 바꿀까요?");
        stubAi("/ai/v1/intent", modify, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "울산으로 바꿔 줘", "31"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(r.path("ask").path("type").asText()).isEqualTo("QUESTION");
        assertThat(goalInDb(sid).path("slots").path("arrival").asText()).isEqualTo("대전");
    }

    /** AI가 바꾸기 중에 날짜를 되묻는 답(예시 ok07). 도착역은 바꾸고 changes에 적음. */
    private ObjectNode modifyAskingDate(String arrival) throws IOException {
        ObjectNode ask = (ObjectNode) c2("ok07-intent-modify-clarify");
        ((ObjectNode) ask.path("goal").path("slots")).put("arrival", arrival);
        ask.putArray("changes").addObject().put("slot", "arrival").put("op", "set").put("value", arrival)
                .put("before", "대전");
        return ask;
    }

    @Test
    void clarifyWithUnlistedChangeIsNotSaved() throws Exception {
        // 도착역만 바꾼다면서 날짜도 바꿔 되물음: 저장 · 되묻기 횟수 모두 그대로(우진님 #38 12/23)
        String sid = startGuiding();
        JsonNode before = goalInDb(sid);
        ObjectNode ask = modifyAskingDate("울산");
        ((ObjectNode) ask.path("goal").path("slots")).put("date", "2026-12-30");
        stubAi("/ai/v1/intent", ask, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "울산으로 바꾸고 날짜도", "41"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(goalInDb(sid)).isEqualTo(before);
        assertThat(sql("select clarify_count::text from guide.guide_session where id = '" + sid + "'")).isEqualTo("0");
    }

    @Test
    void askedDateAlreadyChangedIsNotSaved() throws Exception {
        // 「며칠로 바꿀까요?」라고 물으면서 목표와 changes 양쪽에 새 날짜를 넣음: 아직 말 안 한 값이라 저장 안 함(우진님 #38 12/23)
        String sid = startGuiding();
        JsonNode before = goalInDb(sid);
        ObjectNode ask = modifyAskingDate("울산");
        ObjectNode slots = (ObjectNode) ask.path("goal").path("slots");
        String oldDate = slots.path("date").asText();
        slots.put("date", "2026-12-30");
        ((com.fasterxml.jackson.databind.node.ArrayNode) ask.path("changes")).addObject().put("slot", "date")
                .put("op", "set").put("value", "2026-12-30").put("before", oldDate);
        stubAi("/ai/v1/intent", ask, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "울산으로 바꾸고 날짜도", "41"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(goalInDb(sid)).isEqualTo(before);
        assertThat(sql("select clarify_count::text from guide.guide_session where id = '" + sid + "'")).isEqualTo("0");
    }

    @Test
    void askedDateChangedWhileClarifyingIsNotSaved() throws Exception {
        // 날짜를 묻는 중의 답(kind new)이 또 날짜를 물으면서 날짜를 바꿔 옴: 저장 안 함
        String sid = startGuiding();
        stubAi("/ai/v1/intent", modifyAskingDate("울산"), 0);
        call("/v1/guide/intent", voice(sid, "울산으로 바꾸고 날짜도", "41"), ACCOUNT, 200);
        JsonNode before = goalInDb(sid);
        ObjectNode again = modifyAskingDate("울산");
        again.put("kind", "new");
        ObjectNode slots = (ObjectNode) again.path("goal").path("slots");
        String oldDate = slots.path("date").asText();
        slots.put("date", "2026-12-30");
        again.putArray("changes").addObject().put("slot", "date").put("op", "set").put("value", "2026-12-30")
                .put("before", oldDate);
        stubAi("/ai/v1/intent", again, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "글쎄", "42"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(goalInDb(sid)).isEqualTo(before);
    }

    @Test
    void newRequestMissingWithSlotsIsRejected() throws Exception {
        // 앱 · 할 일을 물으면서 missing에 날짜 · 인원 · 출발역을 같이 적음(C2 S11): 쓰지 않음. 앱 · 할 일만이면 그대로 물음
        for (String about : new String[] {"package", "task"}) {
            for (String slot : new String[] {"date", "passengers", "departure"}) {
                ObjectNode bad = appClarify(null);
                ((ObjectNode) bad.path("clarify")).put("about", about);
                bad.putArray("missing").add("package").add("task").add(slot);
                stubAi("/ai/v1/intent", bad, 0);
                JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
                assertThat(r.path("reason").asText()).as(about + "+" + slot).isEqualTo("AI_RETRY_EXHAUSTED");
            }
        }
        ObjectNode good = appClarify(null);
        good.putArray("missing").add("package").add("task");
        stubAi("/ai/v1/intent", good, 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("ask").path("text").asText()).isEqualTo("어느 앱으로 하실까요?");
    }

    @Test
    void answerAfterClarifyIsCheckedToo() throws Exception {
        // 맞게 적은 되묻기는 통과. 그 대답(kind new)에서 도착역이 몰래 바뀌면 막고, 날짜만 바뀌면 확인으로
        String sid = startGuiding();
        stubAi("/ai/v1/intent", modifyAskingDate("울산"), 0);
        JsonNode ask = call("/v1/guide/intent", voice(sid, "울산으로 바꾸고 날짜도", "41"), ACCOUNT, 200);
        assertThat(ask.path("ask").path("text").asText()).isEqualTo("며칠로 바꿀까요?");
        assertThat(goalInDb(sid).path("slots").path("arrival").asText()).isEqualTo("울산");

        ObjectNode answer = (ObjectNode) c2("ok01-intent-new");
        ObjectNode slots = (ObjectNode) answer.path("goal").path("slots");
        slots.removeAll();
        slots.setAll((ObjectNode) goalInDb(sid).path("slots"));
        String oldDate = slots.path("date").asText();
        slots.put("date", "2026-12-30").put("arrival", "부산");
        answer.putArray("changes").addObject().put("slot", "date").put("op", "set").put("value", "2026-12-30")
                .put("before", oldDate);
        stubAi("/ai/v1/intent", answer, 0);
        JsonNode bad = call("/v1/guide/intent", voice(sid, "30일", "42"), ACCOUNT, 200);
        assertThat(bad.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(goalInDb(sid).path("slots").path("arrival").asText()).isEqualTo("울산");

        slots.put("arrival", "울산");
        stubAi("/ai/v1/intent", answer, 0);
        JsonNode ok = call("/v1/guide/intent", voice(sid, "30일", "43"), ACCOUNT, 200);
        assertThat(ok.path("ask").path("type").asText()).isEqualTo("CONFIRM");
        assertThat(goalInDb(sid).path("slots").path("date").asText()).isEqualTo("2026-12-30");
    }

    @Test
    void appAnswerWithNewValueAndEmptyChangesPasses() throws Exception {
        // 앱을 묻던 중 「코레일톡으로 부산」: AI-02는 앱이 채워지면 changes를 비움 → 막으면 안 됨
        stubAi("/ai/v1/intent", appClarify("book_ticket"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        ObjectNode answer = (ObjectNode) c2("ok01-intent-new");
        ((ObjectNode) answer.path("goal").path("slots")).put("arrival", "부산");
        stubAi("/ai/v1/intent", answer, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "코레일톡으로 부산", "44"), ACCOUNT, 200);
        assertThat(r.path("ask").path("type").asText()).isEqualTo("CONFIRM");
    }

    @Test
    void blankOptionsAreNotButtons() throws Exception {
        // 한도를 넘었는데 선택지가 빈 글자뿐이면 STOP, 섞여 있으면 글자 있는 것만(우진님 #38 12/23)
        for (boolean mixed : new boolean[] {false, true}) {
            ObjectNode task = appClarifyWithOptions(mixed ? new String[] {" ", "기차표 예매", ""} : new String[] {" ", ""});
            ((ObjectNode) task.path("goal")).put("package", "com.korail.talk");
            task.putArray("missing").add("task");
            ((ObjectNode) task.path("clarify")).put("about", "task").put("question", "무엇을 할까요?");
            stubAi("/ai/v1/intent", task, 0);
            JsonNode first = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
            String sid = first.path("sessionId").asText();
            assertThat(first.path("ask").path("options").size()).isEqualTo(mixed ? 1 : 0);
            call("/v1/guide/intent", voice(sid, "글쎄요", "45"), ACCOUNT, 200);
            JsonNode third = call("/v1/guide/intent", voice(sid, "모르겠어요", "46"), ACCOUNT, 200);
            assertThat(third.path("reason").asText()).isEqualTo("CLARIFY_LIMIT");
            assertThat(third.path("status").asText()).isEqualTo(mixed ? "ASK" : "STOP");
            if (mixed) {
                assertThat(third.path("ask").path("options")).hasSize(1);
            }
        }
    }

    @Test
    void lateResendReturnsOldAnswerAndDoesNotEndSession() throws Exception {
        stubAi("/ai/v1/intent", appClarifyWithOptions("코레일톡"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        JsonNode second = call("/v1/guide/intent", voice(sid, "글쎄요", "11"), ACCOUNT, 200);
        JsonNode third = call("/v1/guide/intent", voice(sid, "모르겠어요", "12"), ACCOUNT, 200);
        assertThat(third.path("reason").asText()).isEqualTo("CLARIFY_LIMIT");

        // 버튼만 보여 준 뒤 앞 질문의 요청들이 늦게 다시 옴: 그때 답 그대로, AI도 다시 안 부름
        assertThat(call("/v1/guide/intent", voice(sid, "글쎄요", "11"), ACCOUNT, 200)).isEqualTo(second);
        assertThat(call("/v1/guide/intent", voice(sid, "모르겠어요", "12"), ACCOUNT, 200)).isEqualTo(third);
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).hasSize(3);

        // 세션이 살아 있어 버튼을 누르면 이어 감
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        ObjectNode button = (ObjectNode) voice(sid, "", "13");
        button.putObject("input").put("type", "BUTTON").put("value", "코레일톡");
        assertThat(call("/v1/guide/intent", button, ACCOUNT, 200).path("ask").path("type").asText())
                .isEqualTo("CONFIRM");
    }

    @Test
    void resentYesReturnsOpenAppAgainWithoutAi() throws Exception {
        String sid = startGuiding();
        JsonNode again = call("/v1/guide/intent", withSession(c1("ok03-intent-yes.request"), sid), ACCOUNT, 200);
        assertThat(again).isEqualTo(withSession(c1("ok03-intent-yes.response"), sid));
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).hasSize(1);
    }

    @Test
    void waitedRequestResentAfterRecheckGetsSameAnswer() throws Exception {
        String sid = startGuiding();
        AI.resetAll();
        stubAi("/ai/v1/intent", appClarifyWithOptions("코레일톡"), 1500);
        JsonNode first = voice(sid, "다른 거 할래", "41");
        assertThat(call("/v1/guide/intent", first, ACCOUNT, 200).path("status").asText()).isEqualTo("WAIT");
        ObjectNode recheck = first.deepCopy();
        recheck.remove("input");
        recheck.put("requestId", "6f0d2c1e-0142").put("stuck", "WAITING");
        JsonNode answer = call("/v1/guide/intent", recheck, ACCOUNT, 200);
        assertThat(answer.path("status").asText()).isEqualTo("ASK");

        JsonNode late = call("/v1/guide/intent", first, ACCOUNT, 200);
        assertThat(late.path("ask")).isEqualTo(answer.path("ask"));
        assertThat(late.path("requestId")).isEqualTo(first.path("requestId"));
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).hasSize(1);
    }

    @Test
    void sameRequestAtTheSameTimeIsAppliedOnce() throws Exception {
        stubAi("/ai/v1/intent", appClarifyWithOptions("코레일톡"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        stubAi("/ai/v1/intent", appClarifyWithOptions("코레일톡"), 400);
        JsonNode req = voice(sid, "글쎄요", "11");
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var all = pool.invokeAll(java.util.Collections.nCopies(4,
                    () -> call("/v1/guide/intent", req, ACCOUNT, 200)));
            for (var f : all) {
                assertThat(f.get()).isEqualTo(all.get(0).get());
            }
        }
        assertThat(sql("select clarify_count::text from guide.guide_session where id = '" + sid + "'")).isEqualTo("2");
    }

    @Test
    void knownTaskAndValuesSurviveWhenAiEmptiesThem() throws Exception {
        // 앱만 미정이고 할 일 · 도착역은 아는데 다음 되묻기에서 AI가 모두 비움 → 버튼 단계에서도 남아 있어야 함
        stubAi("/ai/v1/intent", appClarify("book_ticket"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        ObjectNode empty = appClarifyWithOptions("코레일톡");
        ((ObjectNode) empty.path("goal")).putObject("slots");
        stubAi("/ai/v1/intent", empty, 0);
        call("/v1/guide/intent", voice(sid, "글쎄요", "11"), ACCOUNT, 200);
        JsonNode third = call("/v1/guide/intent", voice(sid, "모르겠어요", "12"), ACCOUNT, 200);
        assertThat(third.path("reason").asText()).isEqualTo("CLARIFY_LIMIT");
        JsonNode goal = goalInDb(sid);
        assertThat(goal.path("task").asText()).isEqualTo("book_ticket");
        assertThat(goal.path("slots").path("arrival").asText()).isEqualTo("대전");
    }

    @Test
    void newlyChosenAppSurvivesOverLimit() throws Exception {
        // 세 번째 답에서 앱을 새로 알아냈고 할 일만 모호: 새 앱을 버리고 옛 목표로 돌아가면 안 됨
        stubAi("/ai/v1/intent", appClarifyWithOptions("코레일톡"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        call("/v1/guide/intent", voice(sid, "글쎄요", "11"), ACCOUNT, 200);
        ObjectNode task = appClarifyWithOptions("기차표 예매");
        ((ObjectNode) task.path("goal")).put("package", "com.korail.talk");
        task.putArray("missing").add("task");
        ((ObjectNode) task.path("clarify")).put("about", "task").put("question", "무엇을 할까요?");
        stubAi("/ai/v1/intent", task, 0);
        JsonNode third = call("/v1/guide/intent", voice(sid, "코레일톡", "12"), ACCOUNT, 200);
        assertThat(third.path("reason").asText()).isEqualTo("CLARIFY_LIMIT");
        assertThat(goalInDb(sid).path("package").asText()).isEqualTo("com.korail.talk");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsHaveNoRawSessionId(CapturedOutput log) throws Exception {
        clarifyTwiceThenButtonsThenStop();
        newRequestAskingDateGoesToConfirm();
        modifyWithUnlistedChangeIsRejected();
        assertThat(log.getOut()).contains("clarify limit stop", "new request asked slot", "output rejected")
                .doesNotContain("gs_");
    }

    private JsonNode goalInDb(String sid) throws Exception {
        return mapper.readTree(sql("select goal::text from guide.guide_session where id = '" + sid + "'"));
    }

    private String phaseInDb(String sid) throws Exception {
        return sql("select phase from guide.guide_session where id = '" + sid + "'");
    }

    private static String sql(String q) throws Exception {
        try (var c = PG.getPostgresDatabase().getConnection(); var st = c.createStatement(); var rs = st.executeQuery(q)) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    void newRequestAskingDateGoesToConfirm() throws Exception {
        // 「부산 가는 기차표 끊어 줘」에 AI가 날짜를 되물어도 전하지 않고 시작 확인으로(C2 0.6.7 S11 · 우진님 #30)
        ObjectNode clarify = (ObjectNode) c2("ok01-intent-new");
        clarify.put("status", "clarify");
        ObjectNode slots = ((ObjectNode) clarify.path("goal")).putObject("slots");
        slots.put("arrival", "부산");
        clarify.putArray("missing").add("date");
        clarify.putObject("clarify").put("about", "date").put("question", "며칠에 가세요?");
        clarify.putNull("confirm");
        stubAi("/ai/v1/intent", clarify, 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("ask").path("type").asText()).isEqualTo("CONFIRM");
        assertThat(r.path("ask").path("text").asText()).doesNotContain("며칠");
        assertThat(r.path("goal").path("slots").path("arrival").asText()).isEqualTo("부산");
    }

    @Test
    void textElementPointsToParentButton() throws Exception {
        String sid = startGuiding();
        ObjectNode req = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        // 누를 수 없는 A11Y 글자 칸(idx 6)이 부모 「출발」 버튼(idx 3)을 가리킴(C1 0.12.0)
        ObjectNode label = ((com.fasterxml.jackson.databind.node.ArrayNode) req.path("screen").path("elements"))
                .addObject();
        label.put("idx", 6).put("text", "서울").put("role", "TEXT").put("clickable", false).put("src", "A11Y")
                .put("parentIdx", 3);
        ObjectNode pick = tap();
        pick.put("pick", 6);
        stubAi("/ai/v1/pick", pick, 0);
        JsonNode r = call("/v1/guide/next", req, ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("target").path("idx").asInt()).isEqualTo(3);
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/pick"))
                .withRequestBody(matchingJsonPath("$.candidates[?(@.idx == 6)]")));
    }

    // ---------- 12/22 실기기 시험(우진님 #필기방): 앱 후보 · 앱 고른 뒤 할 일 바뀜 ----------

    /** AI가 등록 안 한 앱(쿠팡)을 후보로 내도 고르기 후보에는 등록 앱만. */
    @Test
    void appQuestionShowsOnlyRegisteredApps() throws Exception {
        ObjectNode clarify = appClarify("cancel_order");
        ((ObjectNode) clarify.path("clarify")).putArray("options").add("코레일톡").add("쿠팡");
        stubAi("/ai/v1/intent", clarify, 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("ask").path("options")).hasSize(1);
        assertThat(r.path("ask").path("options").get(0).asText()).isEqualTo("코레일톡");
    }

    /** WAIT 뒤 다시 물을 때(설치 앱 목록 없음)도 처음 요청의 설치 앱 목록으로 거름(우진님 12/22 #33). */
    @Test
    void waitRecheckKeepsFirstInstalledApps() throws Exception {
        ObjectNode clarify = appClarify("cancel_order");
        ((ObjectNode) clarify.path("clarify")).putArray("options").add("코레일톡").add("배달의민족");
        stubAi("/ai/v1/intent", clarify, 1500);
        ObjectNode first = (ObjectNode) c1("ok02-intent-voice.request");
        first.putArray("installedApps").add("com.korail.talk");
        JsonNode r1 = call("/v1/guide/intent", first, ACCOUNT, 200);
        assertThat(r1.path("status").asText()).isEqualTo("WAIT");

        ObjectNode again = mapper.createObjectNode();
        again.put("sessionId", r1.path("sessionId").asText());
        again.put("requestId", "6f0d2c1e-0001-b");
        again.put("utteranceId", first.path("utteranceId").asText());
        again.put("stuck", "WAITING");
        JsonNode r2 = call("/v1/guide/intent", again, ACCOUNT, 200);
        assertThat(r2.path("status").asText()).isEqualTo("ASK");
        assertThat(r2.path("ask").path("options")).hasSize(1);
        assertThat(r2.path("ask").path("options").get(0).asText()).isEqualTo("코레일톡");
    }

    /** 앱만 골랐는데 AI가 할 일을 바꾸면(주문 취소 → 재주문) 확인(CONFIRM)으로 가지 않고 다시 물음. */
    @Test
    void taskChangeAfterAppPickDoesNotConfirm() throws Exception {
        ObjectNode clarify = appClarify("cancel_order");
        ((ObjectNode) clarify.path("clarify")).putArray("options").add("코레일톡");
        stubAi("/ai/v1/intent", clarify, 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();

        ObjectNode ready = (ObjectNode) c2("ok01-intent-new");
        ((ObjectNode) ready.path("goal")).put("task", "reorder");
        stubAi("/ai/v1/intent", ready, 0);
        ObjectNode button = (ObjectNode) voice(sid, "", "21");
        button.putObject("input").put("type", "BUTTON").put("value", "코레일톡");
        JsonNode r = call("/v1/guide/intent", button, ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("ask").path("type").asText()).isEqualTo("QUESTION");
        assertThat(r.has("goal")).isFalse();
    }

    /** 할 일이 그대로면(앱만 채워짐) 지금처럼 확인으로. */
    @Test
    void sameTaskAfterAppPickConfirms() throws Exception {
        stubAi("/ai/v1/intent", appClarify("book_ticket"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        ObjectNode button = (ObjectNode) voice(sid, "", "22");
        button.putObject("input").put("type", "BUTTON").put("value", "코레일톡");
        JsonNode r = call("/v1/guide/intent", button, ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("ask").path("type").asText()).isEqualTo("CONFIRM");
    }

    private ObjectNode appClarify(String task) throws IOException {
        ObjectNode clarify = (ObjectNode) c2("ok01-intent-new");
        clarify.put("status", "clarify");
        ((ObjectNode) clarify.path("goal")).putNull("package");
        if (task == null) {
            ((ObjectNode) clarify.path("goal")).putNull("task");
        } else {
            ((ObjectNode) clarify.path("goal")).put("task", task);
        }
        clarify.putArray("missing").add("package");
        clarify.putObject("clarify").put("about", "package").put("question", "어느 앱으로 하실까요?");
        clarify.putNull("confirm");
        return clarify;
    }

    // ---------- 12/24 계약(C2 0.7.0 · C1 0.18.0): 앱 열기만 · 목록 밖 앱 이름 · 깔린 앱 없음 ----------

    /** 「코레일톡 열어 줘」(task null): 확인 → 네 → OPEN_APP만. 안내할 일이 없어 next는 AI를 부르지 않고, 이어서 할 일을 말할 수 있음. */
    @Test
    void nextBeforeOpenAppConfirmDoesNotCallPick() throws Exception {
        // 앱 열기만(task null) 확인 중에 next가 먼저 와도 후보를 AI에 보내지 않고, 뒤이은 「네」는 그대로 앱만 엶(우진님 #39 12/23)
        stubAi("/ai/v1/intent", c2("v070-ok03-intent-open-app-only"), 0);
        stubAi("/ai/v1/pick", tap(), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();

        JsonNode next = call("/v1/guide/next", withSession(c1("ok04-next-ai.request"), sid), ACCOUNT, 200);
        assertThat(next.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(next.has("target")).isFalse();
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();

        JsonNode yes = call("/v1/guide/intent", withSession(c1("ok03-intent-yes.request"), sid), ACCOUNT, 200);
        assertThat(yes.path("status").asText()).isEqualTo("OPEN_APP");
        assertThat(yes.has("goal")).isFalse();
    }

    @Test
    void readyWithoutTaskKeyIsRejected() throws Exception {
        // C2 goal.task는 필수 칸: 빠진 것은 null과 다름. 앱 열기로 보지 않음(우진님 #39 12/23)
        for (String example : new String[] {"v070-ok03-intent-open-app-only", "v070-ok01-intent-app-name-ready"}) {
            ObjectNode out = (ObjectNode) c2(example);
            ((ObjectNode) out.path("goal")).remove("task");
            assertRejectedAndSessionKept(out);
        }
    }

    @Test
    void unlistedAppWithoutConfirmKeepsSession() throws Exception {
        // ready인데 confirm이 없으면 틀린 응답: 목록 밖 앱이어도 세션을 끝내지 않음(우진님 #39 12/23)
        ObjectNode out = (ObjectNode) c2("v070-ok01-intent-app-name-ready");
        out.putNull("confirm");
        assertRejectedAndSessionKept(out);
    }

    @Test
    void goalWithMissingKeyOrWrongTypeIsRejected() throws Exception {
        // C2 goal 필수 네 칸과 자료형을 목록 밖 앱 처리 · 세션 저장보다 먼저 봄(우진님 #39 재검토 12/23)
        for (String key : new String[] {"package", "version", "slots"}) {
            ObjectNode out = (ObjectNode) c2("v070-ok01-intent-app-name-ready");
            ((ObjectNode) out.path("goal")).remove(key);
            assertRejectedAndSessionKept(out);
        }
        for (String key : new String[] {"package", "version", "task", "slots"}) {
            // 숫자면 전에는 package · task에서 HTTP 500. 되묻기 답도 같은 목표를 저장하므로 같이 봄
            for (String example : new String[] {"ok01-intent-new", "ok07-intent-modify-clarify"}) {
                ObjectNode out = (ObjectNode) c2(example);
                ((ObjectNode) out.path("goal")).put(key, 7);
                assertRejectedAndSessionKept(out);
            }
        }
        ObjectNode name = (ObjectNode) c2("v070-ok01-intent-app-name-ready");
        ((ObjectNode) name.path("goal")).put("app_name", 7);
        assertRejectedAndSessionKept(name);
    }

    /**
     * 모양은 맞지만 뜻이 틀린 답 3가지: 앱 주소와 앱 이름이 같이 옴 · 목록 밖 앱인데 바꾸기 + task null · 그만하기인데 목표가 남음.
     * 저장하거나 끝내기 전에 막아 하던 목표와 단계가 그대로여야 함(우진님 #39 재검토 12/23 17:13)
     */
    @ParameterizedTest
    @CsvSource({"BOTH_APPS,GUIDING", "BOTH_APPS,CLARIFYING", "MODIFY_NO_TASK,GUIDING", "MODIFY_NO_TASK,CLARIFYING",
            "CANCEL_WITH_GOAL,GUIDING", "CANCEL_WITH_GOAL,CLARIFYING"})
    void contradictoryAnswerKeepsGoalAndPhase(String wrong, String phase) throws Exception {
        ObjectNode bad;
        switch (wrong) {
            case "BOTH_APPS" -> {
                bad = (ObjectNode) c2("ok01-intent-new");
                ((ObjectNode) bad.path("goal")).put("app_name", "우리메모");
            }
            case "MODIFY_NO_TASK" -> {
                bad = (ObjectNode) c2("v070-ok01-intent-app-name-ready");
                bad.put("kind", "modify");
            }
            default -> {
                bad = (ObjectNode) c2("ok05-intent-cancel");
                bad.set("goal", c2("ok01-intent-new").path("goal"));
            }
        }
        String sid;
        if ("GUIDING".equals(phase)) {
            sid = startGuiding();
        } else {
            stubAi("/ai/v1/intent", appClarify("book_ticket"), 0);
            sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        }
        JsonNode goalBefore = goalInDb(sid);
        assertThat(phaseInDb(sid)).isEqualTo(phase);

        stubAi("/ai/v1/intent", bad, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "바꿔 줘", "40"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(goalInDb(sid)).isEqualTo(goalBefore);
        assertThat(phaseInDb(sid)).isEqualTo(phase);
        assertThat(sql("select count(*) from guide.guide_session where ended_at is null and id = '" + sid + "'"))
                .isEqualTo("1");
    }

    /** 목표를 비운 바른 그만하기는 그대로 끝남. */
    @Test
    void cancelWithoutGoalStillStopsGuiding() throws Exception {
        String sid = startGuiding();
        stubAi("/ai/v1/intent", c2("ok05-intent-cancel"), 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "그만할래", "50"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("DONE");
        assertThat(r.path("reason").asText()).isEqualTo("USER_CANCELLED");
    }

    /** 틀린 AI 답이면 다시 말해 달라고 하고, 같은 세션에서 다음 말을 이어 갈 수 있어야 함. */
    private void assertRejectedAndSessionKept(JsonNode out) throws Exception {
        AI.resetAll();
        stubAi("/ai/v1/intent", out, 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");

        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        JsonNode again = call("/v1/guide/intent", voice(r.path("sessionId").asText(), "기차표 예매해 줘", "77"), ACCOUNT, 200);
        assertThat(again.path("ask").path("type").asText()).isEqualTo("CONFIRM");
    }

    @Test
    void openAppOnlyOpensWithoutGuiding() throws Exception {
        stubAi("/ai/v1/intent", c2("v070-ok03-intent-open-app-only"), 0);
        JsonNode r1 = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        String sid = r1.path("sessionId").asText();
        assertThat(r1.path("status").asText()).isEqualTo("ASK");
        assertThat(r1.path("ask").path("type").asText()).isEqualTo("CONFIRM");
        assertThat(r1.has("goal")).isFalse();

        JsonNode r2 = call("/v1/guide/intent", withSession(c1("ok03-intent-yes.request"), sid), ACCOUNT, 200);
        assertThat(r2.path("status").asText()).isEqualTo("OPEN_APP");
        assertThat(r2.path("app").path("package").asText()).isEqualTo("com.korail.talk");
        assertThat(r2.has("goal")).isFalse();

        JsonNode r3 = call("/v1/guide/next", withSession(c1("ok04-next-ai.request"), sid), ACCOUNT, 200);
        assertThat(r3.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();

        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        JsonNode r4 = call("/v1/guide/intent", voice(sid, "내일 부산 가는 표 끊어 줘", "31"), ACCOUNT, 200);
        assertThat(r4.path("goal").path("task").asText()).isEqualTo("book_ticket");
    }

    /** 안내 중 바꾸기에서 할 일이 사라진 답은 쓰지 않음(하던 안내를 잃지 않게). */
    @Test
    void modifyWithoutTaskIsRejected() throws Exception {
        String sid = startGuiding();
        ObjectNode bad = (ObjectNode) c2("v070-ok03-intent-open-app-only");
        bad.put("kind", "modify");
        stubAi("/ai/v1/intent", bad, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "바꿔 줘", "32"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        stubAi("/ai/v1/pick", tap(), 0);
        JsonNode next = call("/v1/guide/next", withSession(c1("ok04-next-ai.request"), sid), ACCOUNT, 200);
        assertThat(next.path("status").asText()).isEqualTo("GUIDE");
    }

    /** 목록 밖 앱 이름(app_name): 폰에 넘길 칸이 없어 STOP + OUT_OF_SCOPE, 세션 끝. */
    @Test
    void unknownAppNameStops() throws Exception {
        stubAi("/ai/v1/intent", c2("v070-ok01-intent-app-name-ready"), 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("STOP");
        assertThat(r.path("reason").asText()).isEqualTo("OUT_OF_SCOPE");
        assertThat(r.path("say").asText()).contains("우리메모");
        JsonNode end = call("/v1/guide/end", withSession(c1("ok09-end.request"), r.path("sessionId").asText()),
                ACCOUNT, 200);
        assertThat(end.path("alreadyEnded").asBoolean()).isTrue();
    }

    /**
     * 앱을 되묻는 중에 next가 먼저 와도 지금 화면의 앱으로 대신하지 않음(우진님 #39 12/24).
     * 목록 밖 앱 이름(app_name)을 알 때도, 그 칸이 null이거나 아예 없을 때도 같음.
     * AI를 부르지 않고 강조도 없음. 목표와 단계는 그대로라 대답을 이어 받을 수 있음.
     */
    @ParameterizedTest
    @ValueSource(strings = {"우리기차", "null", "missing"})
    void nextWhileAskingAppDoesNotPick(String appName) throws Exception {
        ObjectNode clarify = appClarify("book_ticket");
        ObjectNode asked = (ObjectNode) clarify.path("goal");
        switch (appName) {
            case "null" -> asked.putNull("app_name");
            case "missing" -> asked.remove("app_name");
            default -> asked.put("app_name", appName);
        }
        stubAi("/ai/v1/intent", clarify, 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        JsonNode goalBefore = goalInDb(sid);
        assertThat(goalBefore.path("task").asText()).isEqualTo("book_ticket");
        assertThat(goalBefore.path("package").isTextual()).isFalse();
        String phaseBefore = phaseInDb(sid);

        stubAi("/ai/v1/pick", tap(), 0);
        ObjectNode waiting = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        waiting.put("requestId", "req_waiting").put("stuck", "WAITING");
        for (JsonNode req : java.util.List.of(withSession(c1("ok04-next-ai.request"), sid), waiting)) {
            JsonNode r = call("/v1/guide/next", req, ACCOUNT, 200);
            assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
            assertThat(r.path("reason").asText()).isEqualTo("AI_UNSURE");
            assertThat(r.has("target")).isFalse();
        }
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();
        assertThat(goalInDb(sid)).isEqualTo(goalBefore);
        assertThat(phaseInDb(sid)).isEqualTo(phaseBefore);

        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        JsonNode again = call("/v1/guide/intent", voice(sid, "코레일톡으로 해 줘", "38"), ACCOUNT, 200);
        assertThat(again.path("ask").path("type").asText()).isEqualTo("CONFIRM");
    }

    /**
     * 처음엔 코레일톡만 알아 할 일을 되묻고, 다음 답에서 목록 밖 앱 이름과 할 일이 오면 앞의 앱을 이어 붙이지 않음
     * (C2 S12: package와 app_name은 하나만, 우진님 #39 12/24). 앱을 정하기 전에는 AI를 부르지 않음.
     */
    @Test
    void newAppNameWhileAskingDropsOldPackage() throws Exception {
        String sid = askedTaskForKorail();
        ObjectNode second = appClarify("book_ticket");
        ((ObjectNode) second.path("goal")).put("app_name", "우리기차");
        stubAi("/ai/v1/intent", second, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "우리기차로 기차표 예매해 줘", "81"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        JsonNode saved = goalInDb(sid);
        assertThat(saved.path("package").isTextual()).isFalse();
        assertThat(saved.path("app_name").asText()).isEqualTo("우리기차");
        assertThat(saved.path("task").asText()).isEqualTo("book_ticket");

        stubAi("/ai/v1/pick", tap(), 0);
        ObjectNode waiting = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        waiting.put("requestId", "req_waiting").put("stuck", "WAITING");
        for (JsonNode req : java.util.List.of(withSession(c1("ok04-next-ai.request"), sid), waiting)) {
            JsonNode n = call("/v1/guide/next", req, ACCOUNT, 200);
            assertThat(n.path("status").asText()).isEqualTo("PICK_BY_USER");
            assertThat(n.has("target")).isFalse();
        }
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();

        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        JsonNode again = call("/v1/guide/intent", voice(sid, "코레일톡으로 해 줘", "82"), ACCOUNT, 200);
        assertThat(again.path("ask").path("type").asText()).isEqualTo("CONFIRM");
        assertThat(goalInDb(sid).path("app_name").isTextual()).isFalse();
    }

    /** 반대로 앱 이름만 알다가 지원 앱이 정해지면 옛 앱 이름을 이어 붙이지 않음. */
    @Test
    void newPackageWhileAskingDropsOldAppName() throws Exception {
        ObjectNode first = appClarify(null);
        ((ObjectNode) first.path("goal")).put("app_name", "우리기차").putObject("slots");
        stubAi("/ai/v1/intent", first, 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        stubAi("/ai/v1/intent", taskClarify(), 0);
        call("/v1/guide/intent", voice(sid, "코레일톡", "83"), ACCOUNT, 200);
        JsonNode saved = goalInDb(sid);
        assertThat(saved.path("package").asText()).isEqualTo("com.korail.talk");
        assertThat(saved.path("app_name").isTextual()).isFalse();
    }

    /** 목록 밖 앱의 할 일을 알던 중 코레일톡으로 정해지고 할 일은 다시 물으면, 옛 앱의 할 일로 짚지 않음(우진님 #39 12/24). */
    @ParameterizedTest
    @ValueSource(strings = {"book_ticket", "cancel_order"})
    void newPackageWhileAskingDropsOldTask(String task) throws Exception {
        ObjectNode first = appClarify(task);
        ((ObjectNode) first.path("goal")).put("app_name", "우리기차").putObject("slots");
        stubAi("/ai/v1/intent", first, 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        stubAi("/ai/v1/intent", taskClarify(), 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "코레일톡", "85"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(goalInDb(sid).path("package").asText()).isEqualTo("com.korail.talk");
        assertThat(goalInDb(sid).path("task").isTextual()).isFalse();

        stubAi("/ai/v1/pick", tap(), 0);
        ObjectNode waiting = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        waiting.put("requestId", "req_waiting").put("stuck", "WAITING");
        for (JsonNode req : java.util.List.of(withSession(c1("ok04-next-ai.request"), sid), waiting)) {
            JsonNode n = call("/v1/guide/next", req, ACCOUNT, 200);
            assertThat(n.path("status").asText()).isEqualTo("PICK_BY_USER");
            assertThat(n.has("target")).isFalse();
        }
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();
    }

    /** 목록 밖 앱에서 다른 목록 밖 앱으로 바꿔 말한 정상 답을 「값이 다르다」며 막지 않음(사라진 도착역은 changes에 remove로 적혀 옴, C2 S5). */
    @Test
    void otherAppNameWhileAskingIsAccepted() throws Exception {
        ObjectNode first = appClarify("book_ticket");
        ((ObjectNode) first.path("goal")).put("app_name", "우리기차").putObject("slots").put("arrival", "부산");
        stubAi("/ai/v1/intent", first, 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        ObjectNode second = appClarify("book_ticket");
        ((ObjectNode) second.path("goal")).put("app_name", "나라기차").putObject("slots");
        second.putArray("changes").addObject().put("slot", "arrival").put("op", "remove")
                .put("before", "부산").putNull("value");
        stubAi("/ai/v1/intent", second, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "아니 나라기차", "86"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isNotEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(goalInDb(sid).path("app_name").asText()).isEqualTo("나라기차");
        assertThat(goalInDb(sid).path("slots").size()).isZero();
    }

    /**
     * 앱 · 할 일을 이미 알아도 어르신께 그것을 되묻는 중이면 답을 듣기 전에 짚지 않음(우진님 #39 12/24).
     * 앱 = 할 일을 듣고 AI가 앱을 다시 물음(서버가 앞의 package를 이어 둠) · 할 일 = 앱을 듣고 AI가 할 일을 다시 물음.
     */
    @ParameterizedTest
    @ValueSource(strings = {"package", "task"})
    void nextWhileAskingAgainDoesNotCallPick(String about) throws Exception {
        boolean askApp = "package".equals(about);
        String sid;
        if (askApp) {
            sid = askedTaskForKorail();
            ObjectNode again = appClarify("book_ticket");
            ((ObjectNode) again.path("goal")).putObject("slots");
            stubAi("/ai/v1/intent", again, 0);
        } else {
            ObjectNode first = appClarify("book_ticket");
            ((ObjectNode) first.path("goal")).putObject("slots");
            stubAi("/ai/v1/intent", first, 0);
            sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
            stubAi("/ai/v1/intent", taskClarify(), 0);
        }
        JsonNode r = call("/v1/guide/intent", voice(sid, askApp ? "기차표 예매해 줘" : "코레일톡", "87"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(goalInDb(sid).path("package").asText()).isEqualTo("com.korail.talk");
        assertThat(goalInDb(sid).path("task").asText()).isEqualTo("book_ticket");

        stubAi("/ai/v1/pick", tap(), 0);
        ObjectNode waiting = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        waiting.put("requestId", "req_waiting").put("stuck", "WAITING");
        for (JsonNode req : java.util.List.of(withSession(c1("ok04-next-ai.request"), sid), waiting)) {
            JsonNode n = call("/v1/guide/next", req, ACCOUNT, 200);
            assertThat(n.path("status").asText()).isEqualTo("PICK_BY_USER");
            assertThat(n.path("source").asText()).isEqualTo("RULE");
            assertThat(n.has("target")).isFalse();
        }
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();
        // 알아낸 앱 · 할 일은 그대로 남아 다음 답에서 이어 감
        assertThat(goalInDb(sid).path("package").asText()).isEqualTo("com.korail.talk");
        assertThat(goalInDb(sid).path("task").asText()).isEqualTo("book_ticket");
    }

    /** 되묻는 답에 앱이 둘 다 오거나 앱 이름이 공백뿐이면 쓰지 않고, 앞에서 안 목표를 지킴(C2 S12). */
    @ParameterizedTest
    @ValueSource(strings = {"우리기차", " "})
    void clarifyWithWrongAppNameIsRejected(String appName) throws Exception {
        String sid = askedTaskForKorail();
        JsonNode before = goalInDb(sid);
        ObjectNode bad = taskClarify();
        ((ObjectNode) bad.path("goal")).put("app_name", appName);
        if (appName.isBlank()) {
            ((ObjectNode) bad.path("goal")).putNull("package");
        }
        stubAi("/ai/v1/intent", bad, 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "예매", "84"), ACCOUNT, 200);
        assertThat(r.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
        assertThat(goalInDb(sid)).isEqualTo(before);
    }

    /** 코레일톡은 정해졌고 할 일(task)을 되묻는 AI 답. */
    private ObjectNode taskClarify() throws IOException {
        ObjectNode clarify = appClarify(null);
        ((ObjectNode) clarify.path("goal")).put("package", "com.korail.talk").putObject("slots");
        clarify.putArray("missing").add("task");
        clarify.putObject("clarify").put("about", "task").put("question", "코레일톡에서 무엇을 할까요?");
        return clarify;
    }

    private String askedTaskForKorail() throws Exception {
        stubAi("/ai/v1/intent", taskClarify(), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        assertThat(goalInDb(sid).path("package").asText()).isEqualTo("com.korail.talk");
        return sid;
    }

    /** 안내 중에 목록 밖 앱을 말하면 알리고 하던 안내를 이어 감. */
    @Test
    void unknownAppNameWhileGuidingKeepsGuiding() throws Exception {
        String sid = startGuiding();
        stubAi("/ai/v1/intent", c2("v070-ok01-intent-app-name-ready"), 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "우리메모 열어 줘", "33"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("notices").get(0).path("reason").asText()).isEqualTo("UNSUPPORTED_APP");
        assertThat(r.path("goal").path("task").asText()).isEqualTo("book_ticket");
    }

    /** 앱을 되묻는 중인데 그 일을 할 앱이 폰에 없음: 같은 질문을 다시 하지 않고 세션 끝. */
    @Test
    void noInstalledAppWhileAskingStops() throws Exception {
        stubAi("/ai/v1/intent", appClarify("order_food"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200)
                .path("sessionId").asText();
        stubAi("/ai/v1/intent", c2("v070-ok02-intent-no-installed-app"), 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "배달 앱으로 해 줘", "34"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("STOP");
        assertThat(r.path("reason").asText()).isEqualTo("OUT_OF_SCOPE");
        assertThat(r.path("say").asText()).isEqualTo("지금 폰에 그 일을 할 앱이 없어 안내가 어려워요");
        call("/v1/guide/intent", voice(sid, "코레일톡", "35"), ACCOUNT, 404);
    }

    /** 안내 중이면 no_installed_app도 알리기만 하고 이어 감. */
    @Test
    void noInstalledAppWhileGuidingKeepsGuiding() throws Exception {
        String sid = startGuiding();
        stubAi("/ai/v1/intent", c2("v070-ok02-intent-no-installed-app"), 0);
        JsonNode r = call("/v1/guide/intent", voice(sid, "치킨 시켜 줘", "36"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("notices").get(0).path("reason").asText()).isEqualTo("NO_INSTALLED_APP");
    }

    // ---------- 우진님 #31 리뷰(12/21) ----------

    @Test
    void askingForTaskSendsNoGoalWithoutTask() throws Exception {
        // 앱은 정해지고 할 일을 되묻는 중(C2 package 있음 · task null)도 C1 Goal(task 필수)을 어기니 goal을 싣지 않음
        ObjectNode clarify = (ObjectNode) c2("ok01-intent-new");
        clarify.put("status", "clarify");
        ((ObjectNode) clarify.path("goal")).putNull("task");
        ((ObjectNode) clarify.path("goal")).putObject("slots");
        clarify.putArray("missing").add("task");
        clarify.putObject("clarify").put("about", "task").put("question", "코레일톡에서 무엇을 할까요?");
        clarify.putNull("confirm");
        stubAi("/ai/v1/intent", clarify, 0);
        JsonNode r = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        assertThat(r.has("goal")).isFalse();
    }

    @Test
    void clickableOcrTextWithParentPointsToParent() throws Exception {
        // OCR 글자는 누를 수 있다고 와도 부모가 있으면 부모를 짚음(C1 0.12.0)
        JsonNode r = pickOnExtraElement("OCR", true, 6);
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("target").path("idx").asInt()).isEqualTo(3);
    }

    @Test
    void clickableA11yWithParentKeepsItself() throws Exception {
        // A11Y는 누를 수 없는 글자 칸일 때만 부모로 바꿈. 누를 수 있는 칸은 그 칸 그대로
        JsonNode r = pickOnExtraElement("A11Y", true, 6);
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("target").path("idx").asInt()).isEqualTo(6);
    }

    @Test
    void pickNotSentToAiIsNotHighlighted() throws Exception {
        // 후보 150개 상한 밖이라 AI에 보내지 않은 번호를 AI가 돌려주면 강조하지 않음
        String sid = startGuiding();
        ObjectNode req = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        var elements = (com.fasterxml.jackson.databind.node.ArrayNode) req.path("screen").path("elements");
        int last = -1;
        for (int i = 6; elements.size() < 300; i++) {
            elements.addObject().put("idx", i).put("text", "칸" + i).put("role", "TEXT").put("clickable", false)
                    .put("src", "A11Y").put("parentIdx", 3);
            last = i;
        }
        ObjectNode pick = tap();
        pick.put("pick", last);
        stubAi("/ai/v1/pick", pick, 0);
        JsonNode r = call("/v1/guide/next", req, ACCOUNT, 200);
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(r.has("target")).isFalse();
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/pick"))
                .withRequestBody(matchingJsonPath("$.candidates[149]")));
    }

    @Test
    void waitRecheckOnlyAcceptsFirstSentCandidates() throws Exception {
        // 처음 보낸 화면에 없던 번호(6)를 AI가 늦게 돌려주고, WAIT 뒤 다시 물을 때 그 번호가 화면에 생겨도 강조하지 않음
        String sid = startGuiding();
        ObjectNode pick = tap();
        pick.put("pick", 6);
        stubAi("/ai/v1/pick", pick, 1500);
        ObjectNode first = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        JsonNode r1 = call("/v1/guide/next", first, ACCOUNT, 200);
        assertThat(r1.path("status").asText()).isEqualTo("WAIT");

        ObjectNode again = first.deepCopy();
        again.put("requestId", "6f0d2c1e-0004-b");
        again.put("stuck", "WAITING");
        ((com.fasterxml.jackson.databind.node.ArrayNode) again.path("screen").path("elements")).addObject()
                .put("idx", 6).put("text", "부산").put("role", "BUTTON").put("clickable", true).put("src", "A11Y");
        JsonNode r2 = call("/v1/guide/next", again, ACCOUNT, 200);
        assertThat(r2.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).hasSize(1);
    }

    @Test
    void contractViolationsAre400() throws Exception {
        // 우진님 #31(12/21): 계약 밖 endType · 음수 localSteps · 설치 앱 51개 · 잘못된 패키지 이름 · 목록 안 null
        ObjectNode end = (ObjectNode) c1("ok09-end.request");
        assertThat(call("/v1/guide/end", end.deepCopy().put("endType", "FINISHED"), ACCOUNT, 400)
                .path("error").path("code").asText()).isEqualTo("BAD_REQUEST");
        call("/v1/guide/end", end.deepCopy().put("localSteps", -1), ACCOUNT, 400);

        ObjectNode many = (ObjectNode) c1("ok02-intent-voice.request").deepCopy();
        var list = many.putArray("installedApps");
        for (int i = 0; i < 51; i++) {
            list.add("com.example.app" + i);
        }
        call("/v1/guide/intent", many, ACCOUNT, 400);

        ObjectNode badName = (ObjectNode) c1("ok02-intent-voice.request").deepCopy();
        badName.putArray("installedApps").add("코레일톡");
        call("/v1/guide/intent", badName, ACCOUNT, 400);

        ObjectNode nullItem = (ObjectNode) c1("ok02-intent-voice.request").deepCopy();
        nullItem.putArray("installedApps").add("com.korail.talk").addNull();
        call("/v1/guide/intent", nullItem, ACCOUNT, 400);
    }

    /** 같은 번호가 둘이면 어느 칸인지 알 수 없어 엉뚱한 곳을 짚을 수 있음(우진님 12/27 배민). */
    @Test
    void repeatedElementNumberIs400() throws Exception {
        String sid = startGuiding();
        stubAi("/ai/v1/pick", tap(), 0);
        ObjectNode same = nextScreen(sid);
        elements(same).addObject().put("idx", 3).put("text", "도착").put("role", "BUTTON").put("clickable", true)
                .put("src", "A11Y");
        assertThat(call("/v1/guide/next", same, ACCOUNT, 400).path("error").path("code").asText())
                .isEqualTo("BAD_REQUEST");
        ObjectNode textOnly = nextScreen(sid);
        elements(textOnly).addObject().put("idx", 0).put("text", "안내").put("role", "TEXT").put("clickable", false)
                .put("src", "A11Y");
        call("/v1/guide/next", textOnly, ACCOUNT, 400);
        ObjectNode negative = nextScreen(sid);
        ((ObjectNode) elements(negative).get(3)).put("idx", -1);
        call("/v1/guide/next", negative, ACCOUNT, 400);
        ObjectNode empty = nextScreen(sid);
        elements(empty).addNull();
        call("/v1/guide/next", empty, ACCOUNT, 400);
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();
        // 세션은 그대로라 바로 고쳐 보내면 이어짐
        assertThat(call("/v1/guide/next", nextScreen(sid), ACCOUNT, 200).path("status").asText()).isEqualTo("GUIDE");
    }

    /** 앱이 규칙을 어기고 입력 값을 함께 보내도 AI와 응답으로 나가지 않는다(C1 Element.filled). */
    @Test
    void typedValueNeverLeavesTheServer() throws Exception {
        String sid = startGuiding();
        stubAi("/ai/v1/pick", tap(), 0);
        ObjectNode req = nextScreen(sid);
        ((ObjectNode) elements(req).get(3)).put("text", "비밀값하나").put("desc", "받는 주소").put("role", "INPUT")
                .put("editable", true).put("filled", true);
        elements(req).addObject().put("idx", 20).put("text", "비밀값둘").put("role", "INPUT").put("clickable", false)
                .put("editable", true).put("filled", false).put("src", "A11Y");
        elements(req).addObject().put("idx", 21).put("text", "비밀값셋").put("role", "TEXT").put("clickable", false)
                .put("filled", true).put("parentIdx", 3).put("src", "A11Y");
        JsonNode r = call("/v1/guide/next", req, ACCOUNT, 200);
        String sent = AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick"))).get(0).getBodyAsString();
        assertThat(sent).doesNotContain("비밀값").contains("받는 주소").contains("열차 조회");
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("target").path("idx").asInt()).isEqualTo(3);
        assertThat(r.toString()).doesNotContain("비밀값");
        // 다음 화면의 최근 짚은 칸(history)에도 남지 않음
        AI.resetRequests();
        call("/v1/guide/next", nextScreen(sid).put("snapshotId", "snap_after"), ACCOUNT, 200);
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick"))).get(0).getBodyAsString())
                .doesNotContain("비밀값");
    }

    private ObjectNode nextScreen(String sid) throws IOException {
        return (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
    }

    private static com.fasterxml.jackson.databind.node.ArrayNode elements(ObjectNode req) {
        return (com.fasterxml.jackson.databind.node.ArrayNode) req.path("screen").path("elements");
    }

    @Test
    void installedAppsGoToAiWithNames() throws Exception {
        // C1 0.16.3 · C2 0.6.5: 등록 앱만 이름을 붙여 넘기고, 이름을 모르는 앱은 뺌
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        ObjectNode req = (ObjectNode) c1("ok02-intent-voice.request").deepCopy();
        req.putArray("installedApps").add("com.korail.talk").add("com.unknown.app");
        call("/v1/guide/intent", req, ACCOUNT, 200);
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/intent"))
                .withRequestBody(matchingJsonPath("$.installed_apps.length()", equalTo("1")))
                .withRequestBody(matchingJsonPath("$.installed_apps[0].package", equalTo("com.korail.talk")))
                .withRequestBody(matchingJsonPath("$.installed_apps[0].name", equalTo("코레일톡"))));
    }

    /** 앱 이름만 고른 대답에도 깔린 앱을 실어, AI가 또 되물을 때 깔리지 않은 앱을 보기로 내지 않게 한다. */
    @Test
    void appAnswerAlsoCarriesInstalledApps() throws Exception {
        stubAi("/ai/v1/intent", appClarify("cancel_order"), 0);
        String sid = call("/v1/guide/intent", c1("ok02-intent-voice.request"), ACCOUNT, 200).path("sessionId").asText();
        AI.resetAll();
        ObjectNode ready = (ObjectNode) c2("ok01-intent-new");
        ((ObjectNode) ready.path("goal")).put("package", "com.sampleapp").put("task", "cancel_order");
        stubAi("/ai/v1/intent", ready, 0);
        ObjectNode button = (ObjectNode) voice(sid, "", "23");
        button.putObject("input").put("type", "BUTTON").put("value", "배달의민족");
        button.putArray("installedApps").add("com.korail.talk").add("com.sampleapp");
        JsonNode r = call("/v1/guide/intent", button, ACCOUNT, 200);
        assertThat(r.path("ask").path("type").asText()).isEqualTo("CONFIRM");
        assertThat(r.path("goal").path("task").asText()).isEqualTo("cancel_order");
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/intent"))
                .withRequestBody(matchingJsonPath("$.goal.task", equalTo("cancel_order")))
                .withRequestBody(matchingJsonPath("$.installed_apps[1].name", equalTo("배달의민족"))));
    }

    @Test
    void noInstalledAppsInfoSendsNothing() throws Exception {
        // 폰이 정보를 안 보내면(칸 없음 · null) AI에도 싣지 않음 = 정보 없음
        stubAi("/ai/v1/intent", c2("ok01-intent-new"), 0);
        ObjectNode req = (ObjectNode) c1("ok02-intent-voice.request").deepCopy();
        req.remove("installedApps");
        call("/v1/guide/intent", req, ACCOUNT, 200);
        AI.verify(postRequestedFor(urlEqualTo("/ai/v1/intent"))
                .withRequestBody(com.github.tomakehurst.wiremock.client.WireMock.notContaining("installed_apps")));
    }

    private JsonNode pickOnExtraElement(String src, boolean clickable, int pickIdx) throws Exception {
        String sid = startGuiding();
        ObjectNode req = (ObjectNode) withSession(c1("ok04-next-ai.request"), sid);
        ((com.fasterxml.jackson.databind.node.ArrayNode) req.path("screen").path("elements")).addObject()
                .put("idx", 6).put("text", "서울").put("role", "TEXT").put("clickable", clickable).put("src", src)
                .put("parentIdx", 3);
        ObjectNode pick = tap();
        pick.put("pick", pickIdx);
        stubAi("/ai/v1/pick", pick, 0);
        return call("/v1/guide/next", req, ACCOUNT, 200);
    }

    // ---------- 출입증 ----------

    @Test
    void missingOrBadTokenIs401() throws Exception {
        String body = mapper.writeValueAsString(c1("ok02-intent-voice.request"));
        MvcResult none = mvc.perform(MockMvcRequestBuilders.post("/v1/guide/intent").contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn();
        assertThat(none.getResponse().getStatus()).isEqualTo(401);
        assertThat(mapper.readTree(none.getResponse().getContentAsString()).path("error").path("code").asText())
                .isEqualTo("AUTH_EXPIRED");

        String otherKey = TestTokens.sign(ACCOUNT, TestTokens.generate(), Instant.now().plusSeconds(600));
        assertThat(status("/v1/guide/intent", body, otherKey)).isEqualTo(401);
        String expired = TestTokens.sign(ACCOUNT, TestTokens.KEYS, Instant.now().minusSeconds(600));
        assertThat(status("/v1/guide/intent", body, expired)).isEqualTo(401);
    }

    @Test
    void badRequestUsesContractErrorShape() throws Exception {
        JsonNode r = call("/v1/guide/intent", mapper.readTree("{\"requestId\":\"r1\"}"), ACCOUNT, 400);
        assertThat(r.path("error").path("code").asText()).isEqualTo("BAD_REQUEST");
        assertThat(r.path("traceId").asText()).isNotBlank();
    }

    // ---------- 도우미 ----------

    private JsonNode call(String path, JsonNode body, String account, int expectStatus) throws Exception {
        MvcResult res = mvc.perform(MockMvcRequestBuilders.post(path)
                        .header("Authorization", "Bearer " + TestTokens.token(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andReturn();
        assertThat(res.getResponse().getStatus()).as(res.getResponse().getContentAsString()).isEqualTo(expectStatus);
        assertThat(res.getResponse().getHeader("X-Trace-Id")).isNotBlank();
        return mapper.readTree(res.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private int status(String path, String body, String token) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
    }

    private JsonNode withSession(JsonNode node, String sid) {
        ObjectNode copy = node.deepCopy();
        copy.put("sessionId", sid);
        return copy;
    }

    private JsonNode c1(String name) throws IOException {
        return read("/contracts/c1/" + name + ".json");
    }

    /** C2 ok02(TAP 3번)에 확신만 0.92로: 강조 기준 0.9 위. */
    private ObjectNode tap() throws IOException {
        ObjectNode t = (ObjectNode) c2("ok02-pick-tap");
        t.put("confidence", 0.92);
        return t;
    }

    private JsonNode c2(String name) throws IOException {
        return read("/contracts/c2/" + name + ".response.json");
    }

    private JsonNode read(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return mapper.readTree(in);
        }
    }

    private void stubAi(String path, JsonNode body, int delayMs) throws IOException {
        AI.stubFor(post(urlEqualTo(path)).willReturn(json(body, delayMs)));
    }

    private com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(JsonNode body, int delayMs)
            throws IOException {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withFixedDelay(delayMs).withBody(mapper.writeValueAsBytes(body));
    }

    @Test
    void supportQueryReadsPublishedPolicyAndUnknownApps() throws Exception {
        try(var conn=PG.getPostgresDatabase().getConnection();var stmt=conn.createStatement()){
            stmt.execute("CREATE SCHEMA IF NOT EXISTS ops; CREATE TABLE ops.app_category(package text PRIMARY KEY, category text, support text, reason text); CREATE VIEW ops.app_support AS SELECT package,category,support,reason FROM ops.app_category");
            stmt.execute("INSERT INTO ops.app_category VALUES ('org.blocked',null,'BLOCKED','현재 안내를 중지했습니다.'),('org.excluded',null,'EXCLUDED','안내 대상이 아닙니다.'),('com.korail.talk','TRAVEL_AND_LOCAL','SUPPORTED',null)");
        }
        for (String[] pair : new String[][]{{"org.unknown","LEARNING"},{"org.blocked","BLOCKED"},
                {"org.excluded","EXCLUDED"},{"com.korail.talk","SUPPORTED"}}) {
            var res=mvc.perform(MockMvcRequestBuilders.get("/v1/apps/"+pair[0])
                    .header("Authorization","Bearer "+TestTokens.token(ACCOUNT))).andReturn().getResponse();
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(res.getHeader("X-Trace-Id")).isNotEmpty();
            JsonNode out=mapper.readTree(res.getContentAsByteArray());
            assertThat(out.path("support").asText()).isEqualTo(pair[1]);
            assertThat(out.has("category")).isTrue();
            if (pair[1].equals("BLOCKED") || pair[1].equals("EXCLUDED")) {
                assertThat(out.path("reason").asText("")).isNotBlank();
            }
        }
        assertThat(mvc.perform(MockMvcRequestBuilders.get("/v1/apps/org.unknown")).andReturn()
                .getResponse().getStatus()).isEqualTo(401);
    }
}
