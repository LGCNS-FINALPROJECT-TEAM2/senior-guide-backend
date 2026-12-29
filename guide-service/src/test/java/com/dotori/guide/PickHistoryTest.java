package com.dotori.guide;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * C2 pick의 history · step을 서버가 채우는지(12/22 팀 회의 규칙). 가짜 AI가 받은 요청 본문을 본다.
 * 화면이 바뀌면 직전에 짚은 칸 1건 · 재전송 · WAIT 재조회는 0건 · 최근 3건만 · 커넥톰 없으면 step other.
 */
@SpringBootTest(properties = {
        "dotori.ai.wait-budget=1s",
        "dotori.ai.job-deadline=4s",
        "dotori.ai.retry-after=3s"
})
@AutoConfigureMockMvc
class PickHistoryTest {

    static final String ACCOUNT = "acc_test_1";

    static final EmbeddedPostgres PG = startPostgres();
    static final WireMockServer AI = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        AI.start();
    }

    static EmbeddedPostgres startPostgres() {
        try {
            EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
            try (var c = pg.getPostgresDatabase().getConnection(); var st = c.createStatement();
                 InputStream in = PickHistoryTest.class.getResourceAsStream("/db/test-account.sql")) {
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

    @BeforeEach
    void resetAi() {
        AI.resetAll();
    }

    @Test
    void newScreenAddsLastGuidedButton() throws Exception {
        String sid = startGuiding();
        stubPick(0);

        assertThat(next(sid, 1, "출발").path("status").asText()).isEqualTo("GUIDE");
        assertThat(lastPick().path("history").size()).isZero();

        next(sid, 2, "역 고르기");
        assertThat(pickedTexts(lastPick())).containsExactly("출발");
    }

    @Test
    void resendAndWaitRecheckAddNothing() throws Exception {
        String sid = startGuiding();
        // 폰 대기 1초 × 2번 넘게 걸리는 AI(마감 4초 안)
        stubPick(2500);

        // 처음: 늦어서 WAIT → 같은 requestId 재전송(같은 작업, WAIT) → 같은 화면으로 다시 묻기(WAITING) → GUIDE
        ObjectNode first = screen(sid, 1, "출발");
        assertThat(call(first).path("status").asText()).isEqualTo("WAIT");
        assertThat(call(first).path("status").asText()).isEqualTo("WAIT");
        ObjectNode recheck = first.deepCopy();
        recheck.put("requestId", "req-0001-b");
        recheck.put("stuck", "WAITING");
        assertThat(call(recheck).path("status").asText()).isEqualTo("GUIDE");
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).hasSize(1);

        AI.resetAll();
        stubPick(0);
        next(sid, 2, "역 고르기");
        assertThat(pickedTexts(lastPick())).containsExactly("출발");

        // 지난 화면의 늦은 재전송이 와도 새 화면으로 보지 않음
        next(sid, 1, "출발");
        next(sid, 3, "날짜");
        assertThat(pickedTexts(lastPick())).containsExactly("출발", "역 고르기");
    }

    /** 넘겨도 목록이 그대로(NO_MOVE)면 AI를 부르지 않고, 같은 화면 번호로 기억한 scroll 답도 다시 주지 않음(C1 0.18.0). */
    @Test
    void listEndAsksUserToPick() throws Exception {
        String sid = startGuiding();
        ObjectNode scroll = (ObjectNode) read("/contracts/c2/ok02-pick-tap.response.json");
        scroll.put("action", "SCROLL").putNull("pick");
        scroll.putObject("scroll").put("dir", "NEXT");
        AI.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody(mapper.writeValueAsBytes(scroll))));
        ObjectNode first = screen(sid, 1, "수서");
        assertThat(call(first).path("scroll").path("dir").asText()).isEqualTo("NEXT");

        ObjectNode end = first.deepCopy();
        end.put("requestId", "req-0001-end").put("stuck", "NO_MOVE");
        for (int i = 0; i < 2; i++) { // 다시 보내도 같은 답
            JsonNode r = call(end);
            assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
            assertThat(r.path("reason").asText()).isEqualTo("AI_UNSURE");
            assertThat(r.path("source").asText()).isEqualTo("RULE");
            assertThat(r.path("snapshotId").asText()).isEqualTo(first.path("snapshotId").asText());
            assertThat(r.path("say").asText()).isEqualTo("목록 끝까지 봤어요. 화면에서 직접 골라 주세요");
            assertThat(r.has("scroll")).isFalse();
        }
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).hasSize(1);

        // 목록 끝을 말한 뒤에도 새 화면이면 안내가 이어짐
        AI.resetAll();
        stubPick(0);
        assertThat(call(screen(sid, 2, "출발")).path("status").asText()).isEqualTo("GUIDE");
    }

    @Test
    void keepsOnlyLastThree() throws Exception {
        String sid = startGuiding();
        stubPick(0);
        for (int n = 1; n <= 5; n++) {
            next(sid, n, "칸" + n);
        }
        assertThat(pickedTexts(lastPick())).containsExactly("칸2", "칸3", "칸4");
    }

    @Test
    void stepIsOtherWithoutConnectome() throws Exception {
        String sid = startGuiding();
        stubPick(0);
        next(sid, 1, "출발");
        assertThat(lastPick().path("step").asText()).isEqualTo("other");
    }

    /** 앱의 isPopup은 true · false만 AI에 is_popup으로 넘기고, null · 없음이면 칸을 뺌(C1 0.18.0 · C2 0.7.0). */
    @Test
    void popupFlagReachesAi() throws Exception {
        String sid = startGuiding();
        stubPick(0);
        ObjectNode req = screen(sid, 1, "출발");
        ((ObjectNode) req.path("screen")).set("elements",
                read("/contracts/c1/baemin-ok04-next-popup-close.request.json").path("screen").path("elements"));
        JsonNode r = call(req);
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("target").path("idx").asInt()).as("글자 칸 3번을 고르면 부모 버튼").isEqualTo(2);

        JsonNode expected = read("/contracts/c2/baemin-ok02-pick-popup-close.request.json").path("candidates");
        assertThat(popupFlags(lastPick().path("candidates"))).isEqualTo(popupFlags(expected))
                .containsExactly("0=false", "2=true", "3=true", "4=false", "5=없음", "6=없음");
    }

    /** 후보는 150개까지: 150번째는 표시가 그대로 가고 151번째는 후보에 없음. 순번이 아니라 앱 번호(idx)에 붙음. */
    @Test
    void popupFlagAtCandidateLimit() throws Exception {
        String sid = startGuiding();
        stubPick(0);
        ObjectNode req = screen(sid, 1, "출발");
        ArrayNode elements = ((ObjectNode) req.path("screen")).putArray("elements");
        for (int i = 1; i <= 151; i++) {
            elements.addObject().put("idx", i + 2).put("text", "칸" + i).put("role", "BUTTON")
                    .put("clickable", true).put("src", "A11Y").put("isPopup", i >= 150);
        }
        call(req);
        List<String> flags = popupFlags(lastPick().path("candidates"));
        assertThat(flags).hasSize(150).endsWith("151=false", "152=true");
    }

    @Test
    void endedSessionForgetsHistory() throws Exception {
        String sid = startGuiding();
        stubPick(0);
        next(sid, 1, "출발");
        call("/v1/guide/end", withSession(read("/contracts/c1/ok09-end.request.json"), sid));

        // 끝난 세션에 goal을 실어 오면 새 세션: 지난 기록이 따라가지 않음
        ObjectNode again = screen(sid, 2, "역 고르기");
        ObjectNode goal = again.putObject("goal");
        goal.put("task", "book_ticket");
        goal.putObject("slots");
        assertThat(call(again).path("status").asText()).isEqualTo("GUIDE");
        assertThat(lastPick().path("history").size()).isZero();
    }

    // ---------- 도움 ----------

    private String startGuiding() throws Exception {
        stubAi("/ai/v1/intent", read("/contracts/c2/ok01-intent-new.response.json"), 0);
        String sid = call("/v1/guide/intent", read("/contracts/c1/ok02-intent-voice.request.json"))
                .path("sessionId").asText();
        call("/v1/guide/intent", withSession(read("/contracts/c1/ok03-intent-yes.request.json"), sid));
        return sid;
    }

    /** C2 ok02(확신 0.92, 강조 기준 0.9 위): 3번 칸(코레일 ok04 화면의 「출발」 자리)을 TAP. */
    private void stubPick(int delayMs) throws IOException {
        ObjectNode tap = (ObjectNode) read("/contracts/c2/ok02-pick-tap.response.json");
        tap.put("confidence", 0.92);
        stubAi("/ai/v1/pick", tap, delayMs);
    }

    /** n번째 화면(snap · requestId 모두 n으로), 3번 칸 글자를 label로. */
    private ObjectNode screen(String sid, int n, String label) throws IOException {
        ObjectNode req = withSession(read("/contracts/c1/ok04-next-ai.request.json"), sid);
        req.put("requestId", "req-%04d".formatted(n));
        req.put("snapshotId", "snap_%04d".formatted(n));
        for (JsonNode e : req.path("screen").path("elements")) {
            if (e.path("idx").asInt() == 3) {
                ((ObjectNode) e).put("text", label);
            }
        }
        return req;
    }

    private JsonNode next(String sid, int n, String label) throws Exception {
        return call(screen(sid, n, label));
    }

    private JsonNode lastPick() throws IOException {
        List<LoggedRequest> all = AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")));
        assertThat(all).isNotEmpty();
        return mapper.readTree(all.get(all.size() - 1).getBodyAsString());
    }

    private static List<String> popupFlags(JsonNode candidates) {
        List<String> out = new ArrayList<>();
        for (JsonNode c : candidates) {
            out.add(c.path("idx").asInt() + "=" + (c.has("is_popup") ? c.path("is_popup").toString() : "없음"));
        }
        return out;
    }

    private static List<String> pickedTexts(JsonNode pickInput) {
        List<String> out = new ArrayList<>();
        for (JsonNode h : pickInput.path("history")) {
            assertThat(h.size()).as("history 한 건은 picked 칸만(C2 0.6.5)").isEqualTo(1);
            out.add(h.path("picked").asText());
        }
        return out;
    }

    private JsonNode call(ObjectNode nextBody) throws Exception {
        return call("/v1/guide/next", nextBody);
    }

    private JsonNode call(String path, JsonNode body) throws Exception {
        MvcResult res = mvc.perform(MockMvcRequestBuilders.post(path)
                        .header("Authorization", "Bearer " + TestTokens.token(ACCOUNT))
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

    private void stubAi(String path, JsonNode body, int delayMs) throws IOException {
        AI.stubFor(post(urlEqualTo(path)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withFixedDelay(delayMs)
                .withBody(mapper.writeValueAsBytes(body))));
    }
}
