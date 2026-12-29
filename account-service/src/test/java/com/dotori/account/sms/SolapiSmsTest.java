package com.dotori.account.sms;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.dotori.account.TestDb;
import com.dotori.account.TestKeys;
import com.dotori.account.phone.PhoneProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 솔라피 연결. 가짜 솔라피(WireMock)만 부르므로 문자는 한 통도 안 나간다. */
@SpringBootTest(properties = {
        "dotori.phone.hmac-key=test-only-hmac-key-0123456789abcdef",
        "dotori.phone.dev-fixed-code=",
        "dotori.phone.app-hash=AbCdEfGhIjK",
        "dotori.sms.provider=solapi",
        "dotori.sms.solapi.api-key=TESTKEY",
        "dotori.sms.solapi.api-secret=TESTSECRET",
        "dotori.sms.solapi.from=0200000000",
        "dotori.sms.solapi.timeout=700ms"
})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class SolapiSmsTest {

    static final String PHONE = "01000000000";
    static final String PATH = "/messages/v4/send-many/detail";
    static final String OK = """
            {"failedMessageList":[],"groupInfo":{"count":{"total":1,"registeredFailed":0,"registeredSuccess":1}}}""";

    static final EmbeddedPostgres PG = TestDb.start();
    static final WireMockServer SOLAPI = new WireMockServer(wireMockConfig().dynamicPort());

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        SOLAPI.start();
        String url = PG.getJdbcUrl("postgres", "postgres");
        r.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=account");
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("dotori.token.private-key", TestKeys::privatePem);
        r.add("dotori.sms.solapi.base-url", () -> "http://localhost:" + SOLAPI.port());
    }

    @AfterAll
    static void stop() throws Exception {
        SOLAPI.stop();
        PG.close();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JdbcClient db;

    @BeforeEach
    void clean() {
        SOLAPI.resetAll();
        db.sql("TRUNCATE phone_code, phone_guard, phone_verify_token").update();
    }

    @Test
    void sendsOneSmsAndTheCodeInItWorks(CapturedOutput output) throws Exception {
        answer(aResponse().withStatus(200).withBody(OK));

        MvcResult res = sendCode(200);

        LoggedRequest req = onlyRequest();
        JsonNode m = mapper.readTree(req.getBodyAsString()).path("messages");
        assertThat(m.size()).isEqualTo(1);
        assertThat(m.path(0).path("to").asText()).isEqualTo(PHONE);
        assertThat(m.path(0).path("from").asText()).isEqualTo("0200000000");
        assertThat(m.path(0).path("type").asText()).isEqualTo("SMS");
        assertThat(m.path(0).path("autoTypeDetect").isBoolean()).isTrue();
        assertThat(m.path(0).path("autoTypeDetect").asBoolean()).isFalse();
        Matcher text = Pattern.compile("\\[도토리\\] 인증번호 ([0-9]{6})\nAbCdEfGhIjK").matcher(m.path(0).path("text").asText());
        assertThat(text.matches()).isTrue();

        Matcher auth = Pattern.compile("HMAC-SHA256 apiKey=TESTKEY, date=(\\S+), salt=([0-9a-f]{32}), signature=([0-9a-f]{64})")
                .matcher(req.getHeader("Authorization"));
        assertThat(auth.matches()).isTrue();
        assertThat(Duration.between(Instant.parse(auth.group(1)), Instant.now()).abs()).isLessThan(Duration.ofMinutes(1));
        assertThat(auth.group(3)).isEqualTo(SolapiSmsSender.sign("TESTSECRET", auth.group(1) + auth.group(2)));

        String verifyId = mapper.readTree(res.getResponse().getContentAsString()).path("verifyId").asText();
        mvc.perform(post("/v1/auth/phone/verify").header("X-App-Version", "1.0.0").contentType(MediaType.APPLICATION_JSON)
                .content("{\"verifyId\":\"" + verifyId + "\",\"code\":\"" + text.group(1) + "\"}"))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(200));
        assertThat(output.getAll()).doesNotContain(PHONE, text.group(1), "TESTSECRET", "TESTKEY", "0200000000");
    }

    /** openssl로 따로 구한 값과 같은지(우리 코드끼리만 맞는 것을 막음). */
    @Test
    void signatureMatchesOpenssl() {
        assertThat(SolapiSmsSender.sign("secret", "2026-12-28T05:00:00Z0123456789abcdef"))
                .isEqualTo("5f44f33a93e3fc0d858231980d0016d3c0c92f8c37c13ce72f95da1cf5554873");
    }

    /** 확실히 안 나간 실패: 503 + 30초, 보낸 수에 안 셈 → 바로 다시 받을 수 있음. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "400|{\"errorCode\":\"InvalidApiKey\",\"errorMessage\":\"01000000000 raw\"}|http=400 code=InvalidApiKey",
            "402|{\"errorCode\":\"NotEnoughBalance\",\"errorMessage\":\"x\"}|http=402 code=NotEnoughBalance",
            "429|<html>|http=429 code=unknown",
            "302|''|http=302 code=unknown",
            "400|{\"errorCode\":\"01000000000\"}|http=400 code=unknown",
            "200|{\"failedMessageList\":[{\"to\":\"01000000000\",\"statusCode\":\"1062\"}],\"groupInfo\":{\"count\":{\"registeredSuccess\":0}}}|rejected code=1062",
    })
    void definiteFailureIsNotCounted(int status, String body, String logged, CapturedOutput output) throws Exception {
        answer(aResponse().withStatus(status).withBody(body));

        assertBusy(sendCode(503), "30");

        onlyRequest();
        assertThat(count("phone_code")).isZero();
        assertThat(count("phone_guard")).isZero();
        assertThat(output.getAll()).contains("solapi " + logged).doesNotContain(PHONE);

        answer(aResponse().withStatus(200).withBody(OK));
        sendCode(200);
    }

    /** 나갔는지 모르는 실패: 503 + 60초, 보낸 수에 셈, 업체를 다시 부르지 않음. */
    @ParameterizedTest
    @CsvSource({"SERVER_500", "SLOW", "STALLED_BODY", "RESET", "BAD_BODY", "NO_COUNT"})
    void unknownResultIsCounted(String kind, CapturedOutput output) throws Exception {
        answer(switch (kind) {
            case "SERVER_500" -> aResponse().withStatus(500).withBody("{}");
            case "SLOW" -> aResponse().withStatus(200).withBody(OK).withFixedDelay(3000);
            case "STALLED_BODY" -> aResponse().withStatus(200).withBody(OK).withChunkedDribbleDelay(5, 5000);
            case "RESET" -> aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER);
            case "BAD_BODY" -> aResponse().withStatus(200).withBody("<html>");
            default -> aResponse().withStatus(200).withBody("{\"failedMessageList\":[]}");
        });

        long t0 = System.nanoTime();
        assertBusy(sendCode(503), "60");
        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofMillis(2500));

        assertThat(db.sql("SELECT sent_today FROM phone_guard").query(Integer.class).single()).isEqualTo(1);
        answer(aResponse().withStatus(200).withBody(OK));
        MvcResult again = sendCode(429);
        assertThat(Integer.parseInt(again.getResponse().getHeader("Retry-After"))).isBetween(50, 60);
        onlyRequest();
        assertThat(output.getAll()).contains("sms send failed").doesNotContain(PHONE);
    }

    @Test
    void refusedConnectionIsADefiniteFailure() throws Exception {
        int closed;
        try (ServerSocket s = new ServerSocket(0)) {
            closed = s.getLocalPort();
        }
        SolapiSmsSender sender = sender("http://localhost:" + closed, "K", "S", "0200000000", "");
        assertThatThrownBy(() -> sender.send(PHONE, "hi"))
                .isExactlyInstanceOf(SmsSendException.class).hasMessageNotContaining(PHONE);
    }

    @Test
    void textOverOneSmsIsNotSent() {
        SolapiSmsSender sender = sender("http://localhost:" + SOLAPI.port(), "K", "S", "0200000000", "");
        assertThatThrownBy(() -> sender.send(PHONE, "가".repeat(46))).isExactlyInstanceOf(SmsSendException.class);
        SOLAPI.verify(0, postRequestedFor(urlEqualTo(PATH)));
        answer(aResponse().withStatus(200).withBody(OK));
        sender.send(PHONE, "가".repeat(45));
        onlyRequest();
    }

    @ParameterizedTest
    @CsvSource({
            "https://api.solapi.com, '', S, 0200000000, '', API_KEY",
            "https://api.solapi.com, K, ' ', 0200000000, '', API_SECRET",
            "https://api.solapi.com, K, S, '', '', FROM",
            "https://api.solapi.com, K, S, 02-000-0000, '', FROM",
            "https://api.solapi.com, K, S, 0200000000, 000000, DEV_FIXED_CODE",
            "http://api.solapi.com, K, S, 0200000000, '', https",
    })
    void doesNotStartWithBadSettings(String url, String key, String secret, String from, String fixed, String why) {
        assertThatThrownBy(() -> sender(url, key, secret, from, fixed))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(why);
    }

    // ------------------------------------------------------------------

    private SolapiSmsSender sender(String url, String key, String secret, String from, String fixed) {
        PhoneProperties phone = new PhoneProperties(null, 5, null, null, 5, null, null, "", fixed, "");
        return new SolapiSmsSender(new SolapiProperties(url, key, secret, from, Duration.ofSeconds(1), Duration.ofSeconds(2)),
                phone, mapper, Clock.systemUTC());
    }

    private static void answer(ResponseDefinitionBuilder res) {
        SOLAPI.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo(PATH)).willReturn(res));
    }

    private static LoggedRequest onlyRequest() {
        var all = SOLAPI.findAll(postRequestedFor(urlEqualTo(PATH)));
        assertThat(all).hasSize(1);
        return all.get(0);
    }

    private int count(String table) {
        return db.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private MvcResult sendCode(int status) throws Exception {
        MvcResult r = mvc.perform(post("/v1/auth/phone/code").header("X-App-Version", "1.0.0")
                .contentType(MediaType.APPLICATION_JSON).content("{\"phoneNumber\":\"" + PHONE + "\",\"appVersion\":\"0.1.0\"}")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(status);
        return r;
    }

    private void assertBusy(MvcResult r, String retryAfter) throws Exception {
        assertThat(mapper.readTree(r.getResponse().getContentAsString()).path("error").path("code").asText()).isEqualTo("SERVER_BUSY");
        assertThat(r.getResponse().getHeader("Retry-After")).isEqualTo(retryAfter);
        assertThat(r.getResponse().getContentAsString()).doesNotContain(PHONE);
    }
}
