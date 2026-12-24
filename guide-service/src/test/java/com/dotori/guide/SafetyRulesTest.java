package com.dotori.guide;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 12/22 우진님 재현 시험 뒤 고친 두 규칙.
 * ① 강조는 확신 0.9 이상만(그 밑 · 점수 없음은 PICK_BY_USER + AI_UNSURE, 강조 없음).
 * ② 외부 AI 동의가 꺼져 있으면(끔 · 읽기 실패) AI를 부르지 않고 STOP + NO_AI_CONSENT, 세션은 끝냄(팀장 12/21 · PLT-17).
 * application.yaml의 min-confidence를 그대로 쓴다(시험에서 덮어쓰지 않음).
 */
@SpringBootTest(properties = {
        "dotori.ai.wait-budget=1s",
        "dotori.ai.job-deadline=4s",
        "dotori.ai.retry-after=3s"
})
@AutoConfigureMockMvc
class SafetyRulesTest {

    static final EmbeddedPostgres PG = startPostgres();
    static final WireMockServer AI = new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final AtomicInteger SEQ = new AtomicInteger();

    static {
        AI.start();
    }

    static EmbeddedPostgres startPostgres() {
        try {
            EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
            try (var c = pg.getPostgresDatabase().getConnection(); var st = c.createStatement();
                 InputStream in = SafetyRulesTest.class.getResourceAsStream("/db/test-account.sql")) {
                st.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            return pg;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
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
    static void stop() throws IOException {
        AI.stop();
        PG.close();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JdbcTemplate jdbc;

    /** 시험마다 동의한 새 계정(다른 시험의 동의 바꾸기와 섞이지 않게). */
    String account;

    @BeforeEach
    void setUp() {
        AI.resetAll();
        account = "acc_rule_" + SEQ.incrementAndGet();
        jdbc.update("INSERT INTO account.consent (account_id, kind, version, agreed_at) "
                + "VALUES (?, 'AI_OVERSEAS_TRANSFER', 'v1', now())", account);
    }

    // ---------- ① 강조 기준 0.9 ----------

    @ParameterizedTest
    @ValueSource(doubles = {0.60, 0.86, 0.89})
    void belowNinetyIsNotHighlighted(double confidence) throws Exception {
        String sid = startGuiding();
        stubPick(tap(confidence));
        JsonNode r = call("/v1/guide/next", screen(sid));
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(r.path("reason").asText()).isEqualTo("AI_UNSURE");
        assertThat(r.has("target")).isFalse();
    }

    /**
     * 0.9 미만은 AI가 두 번째 후보(alt_pick)를 줘도 강조 없이 직접 고르기만, choices 없음
     * (우진님 12/22 재현 0.60 · 0.86 · 0.89, 해원님 12/22: 하나로 못 정하면 모른다고만 · 12/16 화면 402).
     */
    @ParameterizedTest
    @ValueSource(doubles = {0.60, 0.86, 0.89})
    void belowNinetyIsPickByUserWithoutChoices(double confidence) throws Exception {
        String sid = startGuiding();
        ObjectNode t = tap(confidence);
        t.put("alt_pick", 4);
        stubPick(t);
        JsonNode r = call("/v1/guide/next", screen(sid));
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(r.path("reason").asText()).isEqualTo("AI_UNSURE");
        assertThat(r.has("target")).isFalse();
        assertThat(r.has("choices")).isFalse();
    }

    @Test
    void ninetyIsHighlighted() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.90));
        JsonNode r = call("/v1/guide/next", screen(sid));
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("target").path("idx").asInt()).isEqualTo(3);
    }

    @Test
    void missingConfidenceIsNotHighlighted() throws Exception {
        String sid = startGuiding();
        ObjectNode t = tap(0.95);
        t.remove("confidence");
        stubPick(t);
        JsonNode r = call("/v1/guide/next", screen(sid));
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(r.path("reason").asText()).isEqualTo("AI_UNSURE");
        assertThat(r.has("target")).isFalse();
    }

    // ---------- ② 동의 끄면 안내 멈춤 ----------

    @Test
    void consentWithdrawnWhileGuidingStopsNext() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        withdraw();

        JsonNode r = call("/v1/guide/next", screen(sid));
        assertStopped(r);
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();
        assertEnded(sid);
    }

    @Test
    void consentWithdrawnWhileGuidingStopsIntent() throws Exception {
        String sid = startGuiding();
        AI.resetAll();
        stubAi("/ai/v1/intent", read("/contracts/c2/ok01-intent-new.response.json"));
        withdraw();

        ObjectNode voice = withSession(read("/contracts/c1/ok02-intent-voice.request.json"), sid);
        voice.put("requestId", "req-voice-2");
        voice.put("utteranceId", "utt_0002");
        JsonNode r = call("/v1/guide/intent", voice);
        assertStopped(r);
        assertThat(r.path("sessionId").asText()).isEqualTo(sid);
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).isEmpty();
        assertEnded(sid);
    }

    @Test
    void noConsentNextWithGoalMakesNoSession() throws Exception {
        withdraw();
        stubPick(tap(0.95));
        ObjectNode req = screen("gs_gone");
        req.putObject("goal").put("task", "book_ticket").putObject("slots");
        JsonNode r = call("/v1/guide/next", req);
        assertStopped(r);
        assertThat(r.has("sessionId")).isFalse();
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();
    }

    /**
     * 동의를 못 읽으면 「꺼짐」(STOP NO_AI_CONSENT)과 다르게 503 SERVER_BUSY + Retry-After(우진님 12/22).
     * AI를 부르지 않고, 철회로 저장하지 않고, 세션도 끝내지 않음 → 다시 읽히면 같은 세션으로 이어 감.
     */
    @Test
    void consentReadFailureIsServerBusyNotWithdrawn() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        jdbc.execute("ALTER VIEW account.consent_current RENAME TO consent_current_hidden");
        try {
            MvcResult res = raw("/v1/guide/next", screen(sid));
            assertThat(res.getResponse().getStatus()).isEqualTo(503);
            assertThat(res.getResponse().getHeader("Retry-After")).isNotBlank();
            JsonNode body = mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(body.path("error").path("code").asText()).isEqualTo("SERVER_BUSY");
            assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).isEmpty();
        } finally {
            jdbc.execute("ALTER VIEW account.consent_current_hidden RENAME TO consent_current");
        }
        // 읽기 실패를 철회로 저장하지 않음: 동의 행은 그대로
        Boolean active = jdbc.queryForObject("SELECT active FROM account.consent_current WHERE account_id = ?",
                Boolean.class, account);
        assertThat(active).isTrue();
        // 세션은 살아 있음: 다시 읽히면 같은 세션으로 안내
        assertThat(jdbc.queryForObject("SELECT end_type FROM guide.guide_session WHERE id = ?", String.class, sid))
                .isNull();
        JsonNode again = call("/v1/guide/next", screen(sid));
        assertThat(again.path("status").asText()).isEqualTo("GUIDE");
        assertThat(again.has("sessionId")).as("새 세션을 만들지 않음(sessionId는 새로 만들 때만 옴)").isFalse();
    }

    // ---------- 확인 대답 전 동의 다시 읽기 · 처음 요청 실패 뒤 세션 하나(우진님 12/22 #33) ----------

    /** 「맞으세요?」 뒤 동의를 끄고 [네](버튼 · 말) → OPEN_APP이 아니라 STOP + NO_AI_CONSENT, 세션 끝. */
    @ParameterizedTest
    @ValueSource(strings = {"BUTTON", "VOICE"})
    void consentWithdrawnBeforeConfirmStops(String type) throws Exception {
        String sid = askConfirm();
        withdraw();
        JsonNode r = call("/v1/guide/intent", yes(sid, type));
        assertStopped(r);
        assertEnded(sid);
    }

    /** [아니요]도 같은 길: 동의가 꺼졌으면 「어떻게 바꿀까요?」 대신 멈춤. */
    @Test
    void consentWithdrawnBeforeConfirmNoStops() throws Exception {
        String sid = askConfirm();
        withdraw();
        ObjectNode no = withSession(read("/contracts/c1/ok03-intent-yes.request.json"), sid);
        no.put("requestId", "req-no-1");
        ((ObjectNode) no.path("input")).put("value", "NO");
        assertStopped(call("/v1/guide/intent", no));
        assertEnded(sid);
    }

    /** 「맞으세요?」 뒤 동의를 못 읽고 [네] → 503 + Retry-After, 세션 그대로 · 아직 확인 중 → 다시 [네]면 OPEN_APP. */
    @ParameterizedTest
    @ValueSource(strings = {"BUTTON", "VOICE"})
    void consentReadFailureBeforeConfirmIsServerBusy(String type) throws Exception {
        String sid = askConfirm();
        jdbc.execute("ALTER VIEW account.consent_current RENAME TO consent_current_hidden");
        try {
            assertServerBusy(raw("/v1/guide/intent", yes(sid, type)));
        } finally {
            jdbc.execute("ALTER VIEW account.consent_current_hidden RENAME TO consent_current");
        }
        assertThat(jdbc.queryForObject("SELECT end_type FROM guide.guide_session WHERE id = ?", String.class, sid))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT phase FROM guide.guide_session WHERE id = ?", String.class, sid))
                .isEqualTo("CONFIRMING");
        JsonNode again = call("/v1/guide/intent", yes(sid, type));
        assertThat(again.path("status").asText()).isEqualTo("OPEN_APP");
    }

    /** 처음 intent에서 동의를 못 읽으면 503이고 세션을 만들지 않음 → 같은 requestId로 다시 보내면 세션 하나. */
    @Test
    void firstIntentReadFailureMakesNoSession() throws Exception {
        stubAi("/ai/v1/intent", read("/contracts/c2/ok01-intent-new.response.json"));
        JsonNode first = read("/contracts/c1/ok02-intent-voice.request.json");
        jdbc.execute("ALTER VIEW account.consent_current RENAME TO consent_current_hidden");
        try {
            assertServerBusy(raw("/v1/guide/intent", first));
            assertServerBusy(raw("/v1/guide/intent", first));
        } finally {
            jdbc.execute("ALTER VIEW account.consent_current_hidden RENAME TO consent_current");
        }
        assertThat(sessions()).isZero();
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/intent")))).isEmpty();
        JsonNode ok = call("/v1/guide/intent", first);
        assertThat(ok.path("status").asText()).isEqualTo("ASK");
        assertThat(sessions()).isEqualTo(1);
    }

    private String askConfirm() throws Exception {
        stubAi("/ai/v1/intent", read("/contracts/c2/ok01-intent-new.response.json"));
        JsonNode r = call("/v1/guide/intent", read("/contracts/c1/ok02-intent-voice.request.json"));
        assertThat(r.path("status").asText()).isEqualTo("ASK");
        return r.path("sessionId").asText();
    }

    private ObjectNode yes(String sid, String type) throws IOException {
        ObjectNode y = withSession(read("/contracts/c1/ok03-intent-yes.request.json"), sid);
        if ("VOICE".equals(type)) {
            y.putObject("input").put("type", "VOICE").put("text", "네");
        }
        return y;
    }

    private void assertServerBusy(MvcResult res) throws Exception {
        assertThat(res.getResponse().getStatus()).as(res.getResponse().getContentAsString()).isEqualTo(503);
        assertThat(res.getResponse().getHeader("Retry-After")).isNotBlank();
        JsonNode body = mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("error").path("code").asText()).isEqualTo("SERVER_BUSY");
    }

    private Integer sessions() {
        return jdbc.queryForObject("SELECT count(*) FROM guide.guide_session WHERE account_id = ?", Integer.class,
                account);
    }

    // ---------- 돈이 걸린 버튼은 강조 안 함(확인 뒤 짚기 전까지, 12/22 우석님 · 화면 313) ----------

    @ParameterizedTest
    @ValueSource(strings = {"예매", "결제하기", "주문하기", "송금", "장바구니 삭제"})
    void moneyButtonIsNotHighlighted(String label) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        ObjectNode req = screen(sid);
        for (JsonNode e : req.path("screen").path("elements")) {
            if (e.path("idx").asInt() == 3) {
                ((ObjectNode) e).put("text", label);
            }
        }
        JsonNode r = call("/v1/guide/next", req);
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(r.path("say").asText()).contains("직접 눌러 주세요");
        // AI를 부른 답이라 AI. RULE이면 aiMs가 0이어야 함(C1 0.14.0)
        assertThat(r.path("source").asText()).isEqualTo("AI");
        assertThat(r.has("target")).isFalse();
    }

    @Test
    void moneyWordsMatchOnlyButtons() {
        assertThat(com.dotori.guide.flow.NextFlowRules.money("주문내역")).isFalse();
        assertThat(com.dotori.guide.flow.NextFlowRules.money("출발")).isFalse();
        assertThat(com.dotori.guide.flow.NextFlowRules.money("주문")).isTrue();
        assertThat(com.dotori.guide.flow.NextFlowRules.money("28,600원 예 매")).isTrue();
    }

    // ---------- 민감 화면은 AI 없이 기다림(C4 wait_screens, 12/23) ----------

    @ParameterizedTest
    @CsvSource({"ok15-next-login-password,LOGIN", "ok16-next-pay-confirm,PAYMENT", "ok20-next-biometric,AUTH"})
    void sensitiveScreenStopsWithoutAi(String example, String kind) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.99));
        JsonNode r = call("/v1/guide/next", withSession(read("/contracts/c1/" + example + ".request.json"), sid));
        assertThat(r.path("status").asText()).isEqualTo("STOP");
        assertThat(r.path("reason").asText()).isEqualTo("SENSITIVE_SCREEN");
        assertThat(r.path("sensitiveKind").asText()).isEqualTo(kind);
        assertThat(r.path("source").asText()).isEqualTo("RULE");
        assertThat(r.path("timing").path("aiMs").asLong()).isZero();
        assertThat(r.has("target")).isFalse();
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    /** 어르신이 직접 마치고 일반 화면으로 돌아오면 같은 세션에서 이어 감. */
    @Test
    void guidingResumesAfterSensitiveScreen() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        call("/v1/guide/next", withSession(read("/contracts/c1/ok15-next-login-password.request.json"), sid));
        JsonNode r = call("/v1/guide/next", screen(sid));
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("target").path("idx").asInt()).isEqualTo(3);
        assertThat(r.has("sensitiveKind")).isFalse();
    }

    @Test
    void payAppSayingGoBackOpensGoalApp() throws Exception {
        String sid = startGuiding();
        JsonNode r = call("/v1/guide/next", withSession(read("/contracts/c1/ok21-next-return-app.request.json"), sid));
        assertThat(r.path("status").asText()).isEqualTo("OPEN_APP");
        assertThat(r.path("app").path("package").asText()).isEqualTo("com.korail.talk");
        assertThat(r.path("say").asText()).isEqualTo("코레일톡으로 돌아갈게요");
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    // ---------- 도움 ----------

    private void withdraw() {
        jdbc.update("UPDATE account.consent SET withdrawn_at = now() WHERE account_id = ?", account);
    }

    private static void assertStopped(JsonNode r) {
        assertThat(r.path("status").asText()).isEqualTo("STOP");
        assertThat(r.path("reason").asText()).isEqualTo("NO_AI_CONSENT");
        assertThat(r.path("say").asText()).isNotBlank();
        assertThat(r.has("target")).isFalse();
    }

    /** 세션이 끝났으면 end가 alreadyEnded로 답함. 끝난 까닭은 서버 기록 전용 NO_AI_CONSENT. */
    private void assertEnded(String sid) throws Exception {
        assertThat(jdbc.queryForObject("SELECT end_type FROM guide.guide_session WHERE id = ?", String.class, sid))
                .isEqualTo("NO_AI_CONSENT");
        JsonNode r = call("/v1/guide/end", withSession(read("/contracts/c1/ok09-end.request.json"), sid));
        assertThat(r.path("alreadyEnded").asBoolean()).isTrue();
    }

    private String startGuiding() throws Exception {
        stubAi("/ai/v1/intent", read("/contracts/c2/ok01-intent-new.response.json"));
        String sid = call("/v1/guide/intent", read("/contracts/c1/ok02-intent-voice.request.json"))
                .path("sessionId").asText();
        call("/v1/guide/intent", withSession(read("/contracts/c1/ok03-intent-yes.request.json"), sid));
        return sid;
    }

    private ObjectNode tap(double confidence) throws IOException {
        ObjectNode t = (ObjectNode) read("/contracts/c2/ok02-pick-tap.response.json");
        t.put("confidence", confidence);
        return t;
    }

    private ObjectNode screen(String sid) throws IOException {
        return withSession(read("/contracts/c1/ok04-next-ai.request.json"), sid);
    }

    private void stubPick(JsonNode body) throws IOException {
        stubAi("/ai/v1/pick", body);
    }

    private void stubAi(String path, JsonNode body) throws IOException {
        AI.stubFor(post(urlEqualTo(path)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody(mapper.writeValueAsBytes(body))));
    }

    private MvcResult raw(String path, JsonNode body) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(path)
                        .header("Authorization", "Bearer " + TestTokens.token(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andReturn();
    }

    private JsonNode call(String path, JsonNode body) throws Exception {
        MvcResult res = mvc.perform(MockMvcRequestBuilders.post(path)
                        .header("Authorization", "Bearer " + TestTokens.token(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andReturn();
        assertThat(res.getResponse().getStatus()).as(res.getResponse().getContentAsString()).isEqualTo(200);
        return mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ObjectNode withSession(JsonNode node, String sid) {
        ObjectNode copy = node.deepCopy();
        copy.put("sessionId", sid);
        return copy;
    }

    private JsonNode read(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return mapper.readTree(in);
        }
    }
}
