package com.dotori.guide.ai;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** C4 `c2_call_log`: C2를 부를 때마다 한 줄, 실패도 남기고, 화면 글자는 남기지 않는다. */
class C2CallLogTest {

    static final String PICK_OK = """
            {"action":"TAP","pick":3,"scroll":null,"say":"출발을 눌러 주세요","confidence":0.93,
             "expect_next":null,"alt_pick":4,"ask":null,"blocked":null,
             "meta":{"latency_ms":1800,"llm_latency_ms":1500,"input_tokens":2100,"output_tokens":60,
                     "model":"claude-haiku-5-5","prompt_version":"ai04-v0.1"}}
            """;

    final ObjectMapper mapper = new ObjectMapper();
    WireMockServer ai;
    ListAppender<ILoggingEvent> logs;
    HttpAiClient client;

    @BeforeEach
    void setUp() {
        ai = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        ai.start();
        logs = new ListAppender<>();
        logs.start();
        ((Logger) C2CallLog.LOG).addAppender(logs);
        client = new HttpAiClient(ai.baseUrl(), ai.baseUrl(), Duration.ofSeconds(3), true, mapper);
    }

    @AfterEach
    void tearDown() {
        ((Logger) C2CallLog.LOG).detachAppender(logs);
        ai.stop();
    }

    Map<String, Object> pickInput() {
        return Map.of(
                "goal", Map.of("task", "book_ticket"),
                "step", "other",
                "candidates", List.of(
                        Map.of("idx", 3, "text", "출발", "role", "BUTTON"),
                        Map.of("idx", 4, "text", "홍길동 010-1234-5678", "role", "TEXT")),
                "history", List.of(Map.of("text", "예매")));
    }

    JsonNode onlyLine() throws Exception {
        assertThat(logs.list).hasSize(1);
        return mapper.readTree(logs.list.get(0).getFormattedMessage());
    }

    @Test
    void pickSuccessWritesNumbersOnly() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json").withBody(PICK_OK)));

        client.pick(pickInput(), new AiHeaders("trace-1", "job-1", 1, 8000));

        JsonNode line = onlyLine();
        assertThat(line.path("operation").asText()).isEqualTo("pick");
        assertThat(line.path("trace_id").asText()).isEqualTo("trace-1");
        assertThat(line.path("job_id").asText()).isEqualTo(C2CallLog.hashJobId("job-1"));
        assertThat(line.path("attempt").asInt()).isEqualTo(1);
        assertThat(line.path("http_status").asInt()).isEqualTo(200);
        assertThat(line.path("error_code").isNull()).isTrue();
        assertThat(line.path("candidate_count").asInt()).isEqualTo(2);
        assertThat(line.path("history_count").asInt()).isEqualTo(1);
        assertThat(line.path("step").asText()).isEqualTo("other");
        assertThat(line.path("action").asText()).isEqualTo("TAP");
        assertThat(line.path("pick").asInt()).isEqualTo(3);
        assertThat(line.path("alt_pick").asInt()).isEqualTo(4);
        assertThat(line.path("confidence").asDouble()).isEqualTo(0.93);
        assertThat(line.path("latency_ms").asLong()).isEqualTo(1800);
        assertThat(line.path("llm_latency_ms").asLong()).isEqualTo(1500);
        assertThat(line.path("input_tokens").asLong()).isEqualTo(2100);
        assertThat(line.path("output_tokens").asLong()).isEqualTo(60);
        assertThat(line.path("model").asText()).isEqualTo("claude-haiku-5-5");
        assertThat(line.path("prompt_version").asText()).isEqualTo("ai04-v0.1");
        assertThat(line.path("request_id").asText()).isNotBlank();
        assertThat(line.path("server_wait_ms").asLong()).isGreaterThanOrEqualTo(0);

        // 화면 글자 · 말 · 후보 글자는 어떤 칸에도 없음
        String raw = logs.list.get(0).getFormattedMessage();
        assertThat(raw).doesNotContain("출발", "홍길동", "010-1234-5678", "예매", "눌러 주세요");
    }

    /** C2 0.7.2: 같은 줄에서 원래 점수와 최종 점수 · 판단을 함께 찾는다. */
    @Test
    void modelConfidenceIsLoggedNextToFinalScore() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody(PICK_OK.replace("\"confidence\":0.93", "\"confidence\":0.9,\"model_confidence\":0.82"))));

        client.pick(pickInput(), new AiHeaders("trace-4", "job-4", 1, 8000));

        JsonNode line = onlyLine();
        assertThat(line.path("trace_id").asText()).isEqualTo("trace-4");
        assertThat(line.path("action").asText()).isEqualTo("TAP");
        assertThat(line.path("confidence").asDouble()).isEqualTo(0.9);
        assertThat(line.path("model_confidence").asDouble()).isEqualTo(0.82);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"model_confidence\":null", ",\"model_confidence\":\"담기 버튼\""})
    void missingOrOddModelConfidenceIsNull(String extra) throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody(PICK_OK.replace("\"confidence\":0.93", "\"confidence\":0.93" + extra))));

        assertThat(client.pick(pickInput(), new AiHeaders("trace-5", "job-5", 1, 8000)).path("pick").asInt()).isEqualTo(3);

        JsonNode line = onlyLine();
        assertThat(line.has("model_confidence")).isTrue();
        assertThat(line.path("model_confidence").isNull()).isTrue();
        assertThat(logs.list.get(0).getFormattedMessage()).doesNotContain("담기");
    }

    @Test
    void failureIsLoggedWithCode() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(503)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"code\":\"AI_BUSY\",\"retryable\":true}}")));

        assertThatThrownBy(() -> client.pick(pickInput(), new AiHeaders("trace-2", "job-2", 2, 8000)))
                .isInstanceOf(AiCallException.class);

        JsonNode line = onlyLine();
        assertThat(line.path("http_status").asInt()).isEqualTo(503);
        assertThat(line.path("error_code").asText()).isEqualTo("AI_BUSY");
        assertThat(line.path("attempt").asInt()).isEqualTo(2);
        assertThat(line.path("candidate_count").asInt()).isEqualTo(2);
        assertThat(line.path("latency_ms").isNull()).isTrue();
        assertThat(line.path("action").isMissingNode()).isTrue();
    }

    @Test
    void intentKeepsStatusNotText() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/intent")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json").withBody("""
                        {"kind":"new","status":"out_of_scope","out_of_scope":{"reason":"unsupported_task","message":"그건 어려워요"},
                         "meta":{"latency_ms":900,"llm_latency_ms":700,"input_tokens":1500,"output_tokens":40,
                                 "model":"claude-haiku-5-5","prompt_version":"ai02-v3.7"}}
                        """)));

        client.intent(Map.of("text", "오늘 날씨 어때", "phase", "idle"), new AiHeaders("trace-3", "job-3", 1, 8000));

        JsonNode line = onlyLine();
        assertThat(line.path("operation").asText()).isEqualTo("intent");
        assertThat(line.path("status").asText()).isEqualTo("out_of_scope");
        assertThat(line.path("out_of_scope_reason").asText()).isEqualTo("unsupported_task");
        assertThat(logs.list.get(0).getFormattedMessage()).doesNotContain("날씨", "어려워요");
    }

    // ---- 12/22 우진님 #37 리뷰: 실패 응답의 시간 · 토큰, 실제 HTTP 상태, job_id 가림 ----

    static final String ERROR_WITH_META = """
            {"error":{"code":"%s","message":"x","retryable":true},
             "meta":{"latency_ms":%d,"llm_latency_ms":%s,"input_tokens":%s,"output_tokens":%s,
                     "model":"claude-haiku-5-5","prompt_version":"ai04-v0.1"}}
            """;

    @Test
    void busy503KeepsMetaTimesAndTokens() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(503)
                .withHeader("Content-Type", "application/json")
                .withBody(ERROR_WITH_META.formatted("AI_BUSY", 12, "null", "null", "null"))));

        assertThatThrownBy(() -> client.pick(pickInput(), new AiHeaders("t", "j", 1, 8000)))
                .isInstanceOf(AiCallException.class);

        JsonNode line = onlyLine();
        assertThat(line.path("http_status").asInt()).isEqualTo(503);
        assertThat(line.path("latency_ms").asLong()).isEqualTo(12);
        assertThat(line.path("llm_latency_ms").isNull()).isTrue();
        assertThat(line.path("model").asText()).isEqualTo("claude-haiku-5-5");
        assertThat(line.path("prompt_version").asText()).isEqualTo("ai04-v0.1");
    }

    @Test
    void timeout504KeepsMetaTimesAndTokens() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(504)
                .withHeader("Content-Type", "application/json")
                .withBody(ERROR_WITH_META.formatted("MODEL_TIMEOUT", 7900, "7800", "2100", "0"))));

        assertThatThrownBy(() -> client.pick(pickInput(), new AiHeaders("t", "j", 2, 8000)))
                .isInstanceOf(AiCallException.class);

        JsonNode line = onlyLine();
        assertThat(line.path("http_status").asInt()).isEqualTo(504);
        assertThat(line.path("error_code").asText()).isEqualTo("MODEL_TIMEOUT");
        assertThat(line.path("latency_ms").asLong()).isEqualTo(7900);
        assertThat(line.path("llm_latency_ms").asLong()).isEqualTo(7800);
        assertThat(line.path("input_tokens").asLong()).isEqualTo(2100);
        assertThat(line.path("output_tokens").asLong()).isEqualTo(0);
    }

    @Test
    void successStatusIsTheRealOne() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(203)
                .withHeader("Content-Type", "application/json").withBody(PICK_OK)));

        client.pick(pickInput(), new AiHeaders("t", "j", 1, 8000));

        assertThat(onlyLine().path("http_status").asInt()).isEqualTo(203);
    }

    @Test
    void unreadableSuccessBodyIsLoggedAsClientError() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("not json")));

        assertThatThrownBy(() -> client.pick(pickInput(), new AiHeaders("t", "j", 1, 8000)))
                .isInstanceOf(AiCallException.class)
                .extracting(e -> ((AiCallException) e).code()).isEqualTo("CLIENT_ERROR");

        JsonNode line = onlyLine();
        assertThat(line.path("http_status").asInt()).isEqualTo(200);
        assertThat(line.path("error_code").asText()).isEqualTo("CLIENT_ERROR");
        assertThat(line.path("action").isMissingNode()).isTrue();
    }

    @Test
    void jobIdIsHashedNotRaw() throws Exception {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json").withBody(PICK_OK)));
        String raw = "pick:gs_419c0dc7ad162d45434f3a9b:snap_0001";

        client.pick(pickInput(), new AiHeaders("t", raw, 1, 8000));
        client.pick(pickInput(), new AiHeaders("t", raw, 2, 8000));

        String first = mapper.readTree(logs.list.get(0).getFormattedMessage()).path("job_id").asText();
        String second = mapper.readTree(logs.list.get(1).getFormattedMessage()).path("job_id").asText();
        assertThat(first).hasSize(16).matches("[0-9a-f]{16}").isEqualTo(second);
        assertThat(logs.list.get(0).getFormattedMessage()).doesNotContain("gs_", "snap_", "pick:");
        // AI 쪽에는 원래 값 그대로 감(다시 하기 묶음 · AI 로그 대조용)
        assertThat(ai.getAllServeEvents().get(0).getRequest().getHeader("X-Job-Id")).isEqualTo(raw);
    }

    @Test
    void offWritesNothing() {
        ai.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json").withBody(PICK_OK)));
        HttpAiClient quiet = new HttpAiClient(ai.baseUrl(), ai.baseUrl(), Duration.ofSeconds(3), false, mapper);

        quiet.pick(pickInput(), new AiHeaders("trace-4", "job-4", 1, 8000));

        assertThat(logs.list).isEmpty();
    }
}
