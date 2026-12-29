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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 배민 화면에서 버튼 판단 AI가 늦을 때 /next의 답 순서(5.1.2.2): 잠시만요 → 다시 물음 → 안내 또는 직접 고르기.
 * 빨리 돌리려고 8초 · 15초를 1초 · 3초로 줄였다. 실제 시간은 dev/spring/check_ai_delay.py로 잰다.
 */
@SpringBootTest(properties = {
        "dotori.ai.wait-budget=1s",
        "dotori.ai.job-deadline=3s",
        "dotori.ai.retry-after=3s"
})
@AutoConfigureMockMvc
class NextDelayTest {

    static final EmbeddedPostgres PG = startPostgres();
    static final WireMockServer AI = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        AI.start();
    }

    static EmbeddedPostgres startPostgres() {
        try {
            EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
            try (var c = pg.getPostgresDatabase().getConnection(); var st = c.createStatement();
                 InputStream in = NextDelayTest.class.getResourceAsStream("/db/test-account.sql")) {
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
    static void stop() throws Exception {
        AI.stop();
        PG.close();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @ParameterizedTest(name = "AI {0}ms 지연이면 {1}")
    @CsvSource({"0, GUIDE", "1600, WAIT>GUIDE", "6000, WAIT>PICK_BY_USER"})
    void slowPickWaitsThenGuidesOrLetsUserPick(int delayMs, String expected) throws Exception {
        AI.resetAll();
        ObjectNode pick = (ObjectNode) read("/contracts/c2/ok02-pick-tap.response.json");
        pick.put("confidence", 0.95).put("pick", 4);
        AI.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withFixedDelay(delayMs)
                .withBody(mapper.writeValueAsBytes(pick))));

        ObjectNode req = (ObjectNode) read("/contracts/c1/baemin-ok01-next-ask-sauce.request.json");
        // 없는 세션 번호와 목표를 같이 보내면 서버가 새 세션을 만들어 번호를 준다(C1 0.9.0)
        req.put("sessionId", "gs_none_" + delayMs);
        req.put("snapshotId", "snap_delay_" + delayMs);
        ObjectNode goal = req.putObject("goal");
        goal.put("package", "com.sampleapp").putNull("version").put("task", "order_food")
                .putObject("slots").put("menu", "에그마요");

        long begin = System.nanoTime();
        List<String> flow = new ArrayList<>();
        JsonNode res;
        do {
            req.put("requestId", "delay-" + delayMs + "-" + flow.size());
            res = next(req);
            String status = res.path("status").asText();
            // 짧은 시간에선 WAIT이 두 번 올 수 있어 이어진 WAIT은 하나로 봄
            if (flow.isEmpty() || !flow.get(flow.size() - 1).equals(status)) {
                flow.add(status);
            }
            assertThat(res.path("target").isObject()).as("테두리는 GUIDE에만").isEqualTo("GUIDE".equals(status));
            if ("WAIT".equals(status)) {
                assertThat(res.path("reason").asText()).isEqualTo("AI_TIMEOUT");
                assertThat(res.path("retryAfterMs").asLong()).isEqualTo(3000);
            }
            if (res.hasNonNull("sessionId")) {
                req.put("sessionId", res.path("sessionId").asText());
            }
            req.put("stuck", "WAITING");
        } while ("WAIT".equals(res.path("status").asText()) && System.nanoTime() - begin < 10_000_000_000L);

        assertThat(String.join(">", flow)).isEqualTo(expected);
        if (expected.endsWith("PICK_BY_USER")) {
            assertThat(res.path("reason").asText()).isEqualTo("AI_RETRY_EXHAUSTED");
            assertThat(Duration.ofNanos(System.nanoTime() - begin)).isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
        }
        assertThat(AI.findAll(postRequestedFor(urlEqualTo("/ai/v1/pick")))).as("다시 물어도 AI는 한 번만").hasSize(1);
    }

    private JsonNode next(JsonNode body) throws Exception {
        var res = mvc.perform(MockMvcRequestBuilders.post("/v1/guide/next")
                .header("Authorization", "Bearer " + TestTokens.token("acc_test_1"))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return mapper.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode read(String path) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return mapper.readTree(in);
        }
    }
}
