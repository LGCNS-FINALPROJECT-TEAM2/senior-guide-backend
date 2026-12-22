package com.dotori.account.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.dotori.account.sms.SmsSender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * C1a 완료 기준 시험 10개(실행/C1a_계획_휴대폰인증_1221.md 5절). 계약 C1 0.16.1 예시 ok07 · ok08 · bad05 · bad06을 그대로 보낸다.
 * DB는 진짜 PostgreSQL 17(내장), 시계는 바꿔 끼워 「10분 지남」을 기다리지 않고 본다.
 * 문자는 보내지 않고 시험용 우체통(CapturingSms)에 넣어, 무작위 인증번호를 문자 내용에서 꺼내 쓴다.
 */
@SpringBootTest(properties = {
        "dotori.phone.hmac-key=test-only-hmac-key-0123456789abcdef",
        "dotori.phone.dev-fixed-code="
})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PhoneAuthApiTest {

    static final String PHONE = "01000000000";       // ok07 번호
    static final String OTHER_PHONE = "01099998888";

    static final EmbeddedPostgres PG = startPostgres();

    static EmbeddedPostgres startPostgres() {
        try {
            return EmbeddedPostgres.builder().start();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        // 운영 Compose와 같게 currentSchema=account(표 이름에 스키마를 안 붙임)
        r.add("spring.datasource.url", () -> withSchema(PG.getJdbcUrl("postgres", "postgres")));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("dotori.token.private-key", com.dotori.account.TestKeys::privatePem);
    }

    static String withSchema(String url) {
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=account";
    }

    @AfterAll
    static void stopDb() throws Exception {
        PG.close();
    }

    /** 바꿔 끼우는 시계. 시험마다 2026-12-21 10:00(한국)으로 돌림. */
    static class TestClock extends Clock {
        Instant now;

        void reset() {
            now = Instant.parse("2026-12-21T01:00:00Z");
        }

        void plus(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** 시험용 우체통: 보낸 문자를 기억만 함. */
    static class CapturingSms implements SmsSender {
        final List<String[]> sent = new ArrayList<>();

        @Override
        public void send(String phoneNumber, String text) {
            sent.add(new String[] {phoneNumber, text});
        }

        String lastCode() {
            Matcher m = java.util.regex.Pattern.compile("인증번호 ([0-9]{6})").matcher(sent.get(sent.size() - 1)[1]);
            assertThat(m.find()).isTrue();
            return m.group(1);
        }
    }

    @TestConfiguration
    static class TestBeans {
        @Bean
        @Primary
        TestClock testClock() {
            TestClock c = new TestClock();
            c.reset();
            return c;
        }

        @Bean
        @Primary
        CapturingSms capturingSms() {
            return new CapturingSms();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    TestClock clock;

    @Autowired
    CapturingSms sms;

    @Autowired
    JdbcClient db;

    @Autowired
    PhoneCodeService service;

    @BeforeEach
    void clean() {
        db.sql("TRUNCATE phone_code, phone_guard, phone_verify_token").update();
        sms.sent.clear();
        clock.reset();
    }

    // 1 ------------------------------------------------------------------

    @Test
    void t01_codeMatchesContractExample() throws Exception {
        MvcResult res = send("/v1/auth/phone/code", example("ok07-phone-code.request"), 200);
        JsonNode body = json(res);
        JsonNode expected = example("ok07-phone-code.response");

        assertThat(fieldNames(body)).isEqualTo(fieldNames(expected));
        assertThat(body.path("verifyId").asText()).startsWith("vfy_").hasSizeLessThanOrEqualTo(64);
        assertThat(body.path("codeExpiresIn").asLong()).isEqualTo(expected.path("codeExpiresIn").asLong()); // 600
        assertThat(body.path("resendAfterMs").asLong()).isEqualTo(expected.path("resendAfterMs").asLong()); // 60000
        assertThat(res.getResponse().getHeader("X-Trace-Id")).isNotBlank();
        // 문자 한 통, C4 sms_format 첫 줄(앱 해시 미정이라 끝줄 없음)
        assertThat(sms.sent).hasSize(1);
        assertThat(sms.sent.get(0)[1]).matches("\\[도토리\\] 인증번호 [0-9]{6}");
    }

    // 2 ------------------------------------------------------------------

    @Test
    void t02_rateLimits() throws Exception {
        sendCode(PHONE, 200);
        // 60초 안에 다시 → 429 RATE_LIMITED, 남은 시간 Retry-After
        clock.plus(Duration.ofSeconds(20));
        MvcResult tooSoon = sendCode(PHONE, 429);
        assertError(tooSoon, "RATE_LIMITED");
        assertThat(tooSoon.getResponse().getHeader("Retry-After")).isEqualTo("40");
        // 다른 번호는 상관없음
        sendCode(OTHER_PHONE, 200);

        // 하루 5통까지(이미 1통), 6번째는 429 + 한국 자정까지
        for (int i = 2; i <= 5; i++) {
            clock.plus(Duration.ofSeconds(61));
            sendCode(PHONE, 200);
        }
        clock.plus(Duration.ofSeconds(61));
        MvcResult sixth = sendCode(PHONE, 429);
        assertError(sixth, "RATE_LIMITED");
        long untilMidnight = Long.parseLong(sixth.getResponse().getHeader("Retry-After"));
        assertThat(untilMidnight).isBetween(13 * 3600L, 14 * 3600L); // 10시 넘은 한국 시각 → 자정까지 약 14시간

        // 한국 날짜가 바뀌면 다시 됨
        clock.plus(Duration.ofSeconds(untilMidnight));
        sendCode(PHONE, 200);
    }

    // 3 ------------------------------------------------------------------

    @Test
    void t03_newCodeClosesOldOne() throws Exception {
        String firstId = verifyIdOf(sendCode(PHONE, 200));
        String firstCode = sms.lastCode();
        clock.plus(Duration.ofSeconds(61));
        String secondId = verifyIdOf(sendCode(PHONE, 200));
        String secondCode = sms.lastCode();

        assertError(verify(firstId, firstCode, 401), "VERIFY_EXPIRED");
        verify(secondId, secondCode, 200);
    }

    // 4 ------------------------------------------------------------------

    @Test
    void t04_verifyMatchesContractExampleAndOnlyOnce() throws Exception {
        String id = verifyIdOf(sendCode(PHONE, 200));
        String code = sms.lastCode();

        MvcResult ok = verify(id, code, 200);
        JsonNode body = json(ok);
        JsonNode expected = example("ok08-phone-verify.response");
        assertThat(fieldNames(body)).isEqualTo(fieldNames(expected));
        assertThat(body.path("registered").asBoolean()).isFalse(); // 가입 전 번호
        assertThat(body.path("expiresIn").asLong()).isEqualTo(expected.path("expiresIn").asLong()); // 300
        String token = body.path("phoneVerifyToken").asText();
        assertThat(token).hasSizeBetween(1, 512);

        // DB엔 표의 해시와 상태 NEW만, 5분 뒤 만료
        var row = db.sql("SELECT token_hash, state, expires_at FROM phone_verify_token").query().singleRow();
        assertThat(row.get("token_hash")).isNotEqualTo(token);
        assertThat(row.get("state")).isEqualTo("NEW");

        // 같은 인증번호 두 번째 → 401 VERIFY_EXPIRED(한 번만)
        assertError(verify(id, code, 401), "VERIFY_EXPIRED");
    }

    // 5 ------------------------------------------------------------------

    @Test
    void t05_wrongCodesBlockThePhone() throws Exception {
        String id = verifyIdOf(sendCode(PHONE, 200));
        String code = sms.lastCode();
        String wrong = code.equals("111111") ? "222222" : "111111";

        for (int i = 1; i <= 4; i++) {
            assertError(verify(id, wrong, 401), "VERIFY_FAILED");
        }
        MvcResult fifth = verify(id, wrong, 429);
        assertError(fifth, "LOGIN_BLOCKED");
        assertThat(fifth.getResponse().getHeader("Retry-After")).isEqualTo("600");

        // 막힌 동안은 맞는 번호도 · 새 번호 받기도 429 LOGIN_BLOCKED
        clock.plus(Duration.ofMinutes(3));
        assertError(verify(id, code, 429), "LOGIN_BLOCKED");
        MvcResult resend = sendCode(PHONE, 429);
        assertError(resend, "LOGIN_BLOCKED");
        assertThat(resend.getResponse().getHeader("Retry-After")).isEqualTo("420");

        // 10분이 지나면 풀림. 막힘을 부른 인증번호는 끝났으므로 새로 받아야 함
        clock.plus(Duration.ofMinutes(7).plusSeconds(1));
        assertError(verify(id, code, 401), "VERIFY_EXPIRED");
        String id2 = verifyIdOf(sendCode(PHONE, 200));
        verify(id2, sms.lastCode(), 200);
    }

    @Test
    void t05b_rightCodeResetsWrongCount() throws Exception {
        String id = verifyIdOf(sendCode(PHONE, 200));
        String code = sms.lastCode();
        String wrong = code.equals("111111") ? "222222" : "111111";
        for (int i = 1; i <= 4; i++) {
            verify(id, wrong, 401);
        }
        verify(id, code, 200);

        // 틀린 수가 0으로 돌아가서, 새 번호에서 다시 4번 틀려도 아직 401(막히지 않음)
        clock.plus(Duration.ofSeconds(61));
        String id2 = verifyIdOf(sendCode(PHONE, 200));
        for (int i = 1; i <= 4; i++) {
            assertError(verify(id2, wrong, 401), "VERIFY_FAILED");
        }
    }

    // 6 ------------------------------------------------------------------

    @Test
    void t06_expiredOrUnknownVerifyId() throws Exception {
        String id = verifyIdOf(sendCode(PHONE, 200));
        String code = sms.lastCode();
        clock.plus(Duration.ofMinutes(10)); // 딱 10분 = 지남(만료 시각은 포함 안 함)
        assertError(verify(id, code, 401), "VERIFY_EXPIRED");
        assertError(verify("vfy_unknown", "123456", 401), "VERIFY_EXPIRED");
    }

    // 7 ------------------------------------------------------------------

    @Test
    void t07_badShapes() throws Exception {
        assertError(send("/v1/auth/phone/verify", example("bad05-phone-code-5digits.request"), 400), "BAD_REQUEST");
        assertError(send("/v1/auth/phone/code", example("bad06-phone-dash.request"), 400), "BAD_REQUEST");
        assertError(sendRaw("/v1/auth/phone/code", "{}", 400), "BAD_REQUEST");
        assertError(sendRaw("/v1/auth/phone/code", "{\"phoneNumber\":\"01000000000\"}", 400), "BAD_REQUEST");
        assertError(sendRaw("/v1/auth/phone/code", "not json", 400), "BAD_REQUEST");
        assertThat(sms.sent).isEmpty();
    }

    // 8 ------------------------------------------------------------------

    @Test
    void t08_noRawPhoneCodeOrTokenInLogsResponsesOrDb(CapturedOutput output) throws Exception {
        MvcResult c = sendCode(PHONE, 200);
        String id = verifyIdOf(c);
        String code = sms.lastCode();
        verify(id, code.equals("111111") ? "222222" : "111111", 401);
        MvcResult v = verify(id, code, 200);
        String token = json(v).path("phoneVerifyToken").asText();
        send("/v1/auth/phone/code", example("bad06-phone-dash.request"), 400);

        String responses = c.getResponse().getContentAsString() + v.getResponse().getContentAsString();
        assertThat(responses).doesNotContain(PHONE).doesNotContain(code);

        String dump = String.join("|", db.sql("""
                SELECT concat_ws(',', verify_id, phone_key, code_hash) FROM phone_code
                UNION ALL SELECT concat_ws(',', phone_key) FROM phone_guard
                UNION ALL SELECT concat_ws(',', token_hash, phone_key) FROM phone_verify_token""")
                .query(String.class).list());
        assertThat(dump).doesNotContain(PHONE).doesNotContain(code).doesNotContain(token);

        assertThat(output.getAll())
                .doesNotContain(PHONE).doesNotContain("010-0000-0000")
                .doesNotContain("인증번호 " + code).doesNotContain(token)
                .contains("path=/v1/auth/phone/code"); // 로그 자체는 남음(경로 · 상태 · 시간)
    }

    // 9 ------------------------------------------------------------------

    @Test
    void t09_fixedCodeOnlyInDevProfiles() {
        assertThat(DevFixedCode.resolve("", env())).isNull();
        assertThat(DevFixedCode.resolve(null, env("prod"))).isNull();
        assertThat(DevFixedCode.resolve("000000", env("dev"))).isEqualTo("000000");
        assertThat(DevFixedCode.resolve("000000", env("test"))).isEqualTo("000000");
        // 운영 · 프로필 없음에서 켜져 있으면 시작 거부
        assertThatThrownBy(() -> DevFixedCode.resolve("000000", env("prod"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DevFixedCode.resolve("000000", env())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DevFixedCode.resolve("12345", env("dev"))).isInstanceOf(IllegalStateException.class);
        assertThat(DevFixedCode.resolve("000000", env("dev", "local"))).isEqualTo("000000");
        // 열쇠가 짧으면 시작 거부
        assertThatThrownBy(() -> new PhoneHasher(props("short", "")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void t09c_fixedCodeRefusedWhenProdMixedWithDev() {
        // 운영과 개발 프로필이 함께 켜지면 순서와 상관없이 시작 거부(우진님 #32 리뷰)
        assertThatThrownBy(() -> DevFixedCode.resolve("000000", env("prod", "dev")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DevFixedCode.resolve("000000", env("dev", "prod")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void t09b_fixedCodeIsUsedWhenAllowed() throws Exception {
        PhoneCodeService devService = new PhoneCodeService(db, new PhoneHasher(props(KEY, "000000")), sms, clock,
                props(KEY, "000000"), env("dev"));
        var issued = devService.sendCode(PHONE);
        assertThat(sms.lastCode()).isEqualTo("000000");
        // 같은 DB · 같은 열쇠의 본 서버(=다른 서버)로 확인해도 됨
        verify(issued.verifyId(), "000000", 200);
    }

    // 10 -----------------------------------------------------------------

    @Test
    void t10_secondServerSharingTheDbCanVerify() throws Exception {
        // 「2번 서버」: 같은 DB · 같은 열쇠 · 같은 설정, 기억하는 것 없는 새 객체
        PhoneCodeService server2 = new PhoneCodeService(db, new PhoneHasher(props(KEY, "")), sms, clock,
                props(KEY, ""), env());
        String id = verifyIdOf(sendCode(PHONE, 200)); // 1번 서버(HTTP)
        var verified = server2.verify(id, sms.lastCode());
        assertThat(verified.phoneVerifyToken()).isNotBlank();

        // 반대로 2번이 보낸 번호의 한도도 1번이 앎
        clock.plus(Duration.ofSeconds(61));
        server2.sendCode(OTHER_PHONE);
        assertError(sendCode(OTHER_PHONE, 429), "RATE_LIMITED");
    }

    // ------------------------------------------------------------------ 도움

    static final String KEY = "test-only-hmac-key-0123456789abcdef";

    @Autowired
    PhoneProperties realProps;

    PhoneProperties props(String key, String fixed) {
        PhoneProperties p = realProps;
        return new PhoneProperties(p.codeTtl(), p.maxWrong(), p.block(), p.resendInterval(), p.dailyPerPhone(),
                p.verifyTokenTtl(), p.dayZone(), key, fixed, p.appHash());
    }

    static Environment env(String... profiles) {
        MockEnvironment e = new MockEnvironment();
        e.setActiveProfiles(profiles);
        return e;
    }

    MvcResult sendCode(String phone, int status) throws Exception {
        return sendRaw("/v1/auth/phone/code",
                "{\"phoneNumber\":\"" + phone + "\",\"appVersion\":\"0.1.0\"}", status);
    }

    MvcResult verify(String verifyId, String code, int status) throws Exception {
        return sendRaw("/v1/auth/phone/verify", "{\"verifyId\":\"" + verifyId + "\",\"code\":\"" + code + "\"}", status);
    }

    MvcResult send(String path, JsonNode body, int status) throws Exception {
        return sendRaw(path, mapper.writeValueAsString(body), status);
    }

    MvcResult sendRaw(String path, String body, int status) throws Exception {
        MvcResult r = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
        assertThat(r.getResponse().getStatus()).as(path + " " + r.getResponse().getContentAsString()).isEqualTo(status);
        return r;
    }

    String verifyIdOf(MvcResult r) throws Exception {
        return json(r).path("verifyId").asText();
    }

    JsonNode json(MvcResult r) throws Exception {
        return mapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    void assertError(MvcResult r, String code) throws Exception {
        JsonNode b = json(r);
        assertThat(b.path("error").path("code").asText()).isEqualTo(code);
        assertThat(b.path("traceId").asText()).isEqualTo(r.getResponse().getHeader("X-Trace-Id"));
    }

    JsonNode example(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/contracts/c1/" + name + ".json")) {
            return mapper.readTree(in);
        }
    }

    static List<String> fieldNames(JsonNode n) {
        List<String> names = new ArrayList<>();
        for (Iterator<String> it = n.fieldNames(); it.hasNext(); ) {
            names.add(it.next());
        }
        names.sort(null);
        return names;
    }
}
