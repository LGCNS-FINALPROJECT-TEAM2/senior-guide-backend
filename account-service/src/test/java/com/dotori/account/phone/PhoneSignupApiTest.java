package com.dotori.account.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.dotori.account.TestDb;
import com.dotori.account.TestKeys;
import com.dotori.account.sms.SmsSender;
import com.dotori.account.token.JwtTokenIssuer;
import com.dotori.account.token.TokenIssuer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * WBS 5.2.1.2 휴대폰 가입 · 로그인 중복 계정 막기(C1 /v1/auth/phone/signup · login, 0.13.0 ~ 0.15.4).
 * 계약 예시 account ok09 · ok10 · ok11 · fail02 · bad07을 보낸다. 출입증은 진짜 발급기(RS256, 시험용 열쇠 한 쌍)로 찍고,
 * 발급 앞에서 일부러 잠깐 멈춰 가입 트랜잭션이 열려 있는 동안 두 번째 요청이 들어오게 한다(동시 가입 시험).
 */
@SpringBootTest(properties = {
        "dotori.phone.hmac-key=test-only-hmac-key-0123456789abcdef",
        "dotori.phone.dev-fixed-code="
})
@AutoConfigureMockMvc
class PhoneSignupApiTest {

    static final String PHONE = "01000000000";   // 계약 예시 번호
    static final String OTHER_PHONE = "01099998888";

    static final EmbeddedPostgres PG = TestDb.start();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> {
            String url = PG.getJdbcUrl("postgres", "postgres");
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=account";
        });
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("dotori.token.private-key", TestKeys::privatePem);
    }

    @AfterAll
    static void stopDb() throws Exception {
        PG.close();
    }

    static class TestClock extends Clock {
        volatile Instant now;

        void reset() {
            now = Instant.parse("2026-12-22T01:00:00Z");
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

    static class CapturingSms implements SmsSender {
        final List<String> sent = new ArrayList<>();

        @Override
        public synchronized void send(String phoneNumber, String text) {
            sent.add(text);
        }

        synchronized String lastCode() {
            Matcher m = java.util.regex.Pattern.compile("인증번호 ([0-9]{6})").matcher(sent.get(sent.size() - 1));
            assertThat(m.find()).isTrue();
            return m.group(1);
        }
    }

    /** 진짜 발급기 앞에서 150ms 멈춰 가입 트랜잭션을 열어 둔다(동시 가입 시험용). */
    static class SlowTokens implements TokenIssuer {
        final TokenIssuer real;

        SlowTokens(TokenIssuer real) {
            this.real = real;
        }

        @Override
        public Issued issue(String accountId) {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return real.issue(accountId);
        }

        @Override
        public Issued renew(String accountId, java.util.UUID sessionId) {
            return real.renew(accountId, sessionId);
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

        @Bean
        @Primary
        TokenIssuer slowTokens(JwtTokenIssuer real) {
            return new SlowTokens(real);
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

    @BeforeEach
    void clean() {
        db.sql("TRUNCATE phone_code, phone_guard, phone_verify_token, refresh_token, login_method, consent_event, account").update();
        sms.sent.clear();
        clock.reset();
    }

    // ------------------------------------------------------------------ 한 바퀴

    @Test
    void signupMatchesExampleThenVerifySaysRegistered() throws Exception {
        JsonNode verified = verified(PHONE);
        assertThat(verified.path("registered").asBoolean()).isFalse();

        MvcResult res = auth("signup", PHONE, verified.path("phoneVerifyToken").asText(), 200);
        JsonNode body = json(res);
        assertThat(fieldNames(body)).isEqualTo(fieldNames(example("ok09-phone-signup.response")));
        String accountId = body.path("accountId").asText();
        assertThat(accountId).startsWith("acc_").hasSizeLessThanOrEqualTo(64);
        assertThat(body.path("expiresIn").asLong()).isEqualTo(900);

        // DB에는 번호 원문 없이 phone_key만
        var m = db.sql("SELECT type, subject FROM login_method").query().singleRow();
        assertThat(m.get("type")).isEqualTo("PHONE");
        assertThat((String) m.get("subject")).hasSize(64).doesNotContain(PHONE);

        // 다음에 번호를 확인하면 registered true → 로그인 → 같은 계정
        clock.plus(Duration.ofSeconds(61));
        JsonNode again = verified(PHONE);
        assertThat(again.path("registered").asBoolean()).isTrue();
        JsonNode login = json(auth("login", PHONE, again.path("phoneVerifyToken").asText(), 200));
        assertThat(login.path("accountId").asText()).isEqualTo(accountId);
        assertThat(accounts()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 출입증 · 새로 받기 표

    @Test
    void tokensWorkWithGuideServiceCheck() throws Exception {
        String t = token(PHONE);
        JsonNode signup = json(auth("signup", PHONE, t, 200));
        String accountId = signup.path("accountId").asText();
        assertThat(signup.path("expiresIn").asLong()).isEqualTo(900);

        // 안내 서비스 SecurityConfig와 같은 확인: 공개키 RS256 NimbusJwtDecoder → sub
        NimbusJwtDecoder guide = NimbusJwtDecoder.withPublicKey(TestKeys.publicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        // exp 검사는 시험 시계 기준(서버가 시험 시계로 찍었으므로)
        var timestamps = new org.springframework.security.oauth2.jwt.JwtTimestampValidator();
        timestamps.setClock(clock);
        guide.setJwtValidator(timestamps);
        Jwt jwt = guide.decode(signup.path("accessToken").asText());
        assertThat(jwt.getSubject()).isEqualTo(accountId);
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("dotori-account");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));

        // 다른 열쇠로는 통과 못 함
        var otherKeys = java.security.KeyPairGenerator.getInstance("RSA");
        otherKeys.initialize(2048);
        JwtDecoder wrong = NimbusJwtDecoder.withPublicKey(
                (java.security.interfaces.RSAPublicKey) otherKeys.generateKeyPair().getPublic()).build();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> wrong.decode(signup.path("accessToken").asText()))
                .isInstanceOf(JwtException.class);

        // 로그인도 새 출입증 · 새 표. 새로 받기 표는 DB에 HMAC만, 30일
        clock.plus(Duration.ofSeconds(61));
        JsonNode again = json(auth("login", PHONE, token(PHONE), 200));
        assertThat(again.path("refreshToken").asText()).isNotEqualTo(signup.path("refreshToken").asText());
        assertThat(guide.decode(again.path("accessToken").asText()).getSubject()).isEqualTo(accountId);

        var rows = db.sql("SELECT account_id, token_hash, created_at, expires_at FROM refresh_token").query().listOfRows();
        assertThat(rows).hasSize(2);
        for (var row : rows) {
            assertThat(row.get("account_id")).isEqualTo(accountId);
            assertThat((String) row.get("token_hash")).hasSize(64)
                    .isNotEqualTo(signup.path("refreshToken").asText())
                    .isNotEqualTo(again.path("refreshToken").asText());
        }
        assertThat(db.sql("SELECT count(*) FROM refresh_token WHERE expires_at - created_at = interval '30 days'")
                .query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void emptyOrBadPrivateKeyStopsStartup() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jwtIssuerWithKey(""))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ACCOUNT_JWT_PRIVATE_KEY");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jwtIssuerWithKey("not-a-key"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ACCOUNT_JWT_PRIVATE_KEY");
    }

    // ------------------------------------------------------------------ 동시 가입 → 계정 1개

    @Test
    void twoPhonesSigningUpTogetherMakeOneAccount() throws Exception {
        String a = token(PHONE);
        clock.plus(Duration.ofSeconds(61));
        String b = token(PHONE);

        List<Integer> statuses = together(() -> auth("signup", PHONE, a, -1), () -> auth("signup", PHONE, b, -1));
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(accounts()).isEqualTo(1);
    }

    @Test
    void sameTokenSentTwiceTogetherMakesOneAccount() throws Exception {
        String t = token(PHONE);
        List<Integer> statuses = together(() -> auth("signup", PHONE, t, -1), () -> auth("signup", PHONE, t, -1));
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(accounts()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 같은 표 다시 쓰기(C1 0.15.2 · 0.15.4)

    @Test
    void lostSignupReplyRetriesWithSameTokenThenLogsIn() throws Exception {
        String t = token(PHONE);
        // 첫 가입은 됐는데 답을 잃음
        String accountId = json(auth("signup", PHONE, t, 200)).path("accountId").asText();

        // 같은 표로 가입 한 번 더 → 409 PHONE_TAKEN(fail02), 계정은 더 안 생김
        MvcResult taken = auth("signup", PHONE, t, 409);
        assertError(taken, "PHONE_TAKEN");
        assertThat(fieldNames(json(taken))).isEqualTo(fieldNames(example("fail02-phone-taken.response")));
        assertThat(accounts()).isEqualTo(1);

        // 409 → 같은 표로 로그인(ok10): 같은 계정, 새 출입증
        JsonNode login = json(auth("login", PHONE, t, 200));
        assertThat(fieldNames(login)).isEqualTo(fieldNames(example("ok10-phone-signup-retry-login.response")));
        assertThat(login.path("accountId").asText()).isEqualTo(accountId);

        // 로그인에 쓴 표는 다 씀: 로그인 · 가입 모두 403
        assertError(auth("login", PHONE, t, 403), "PHONE_VERIFY_REQUIRED");
        assertError(auth("signup", PHONE, t, 403), "PHONE_VERIFY_REQUIRED");
    }

    @Test
    void firstSignupNeverArrivedSoRetryIs200() throws Exception {
        // ok11: 첫 요청이 서버에 안 닿음 = 서버는 한 번만 받음 → 200으로 끝
        String t = token(PHONE);
        JsonNode body = json(auth("signup", PHONE, t, 200));
        assertThat(fieldNames(body)).isEqualTo(fieldNames(example("ok11-phone-signup-retry-ok.response")));
        assertThat(accounts()).isEqualTo(1);
    }

    @Test
    void otherPhoneSignedUpFirstSoMineLogsIn() throws Exception {
        String mine = token(PHONE);
        clock.plus(Duration.ofSeconds(61));
        String theirs = token(PHONE);
        String accountId = json(auth("signup", PHONE, theirs, 200)).path("accountId").asText();

        assertError(auth("signup", PHONE, mine, 409), "PHONE_TAKEN");
        assertThat(json(auth("login", PHONE, mine, 200)).path("accountId").asText()).isEqualTo(accountId);
        assertThat(accounts()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 표 검사

    @Test
    void badTokensAre403() throws Exception {
        String t = token(PHONE);
        assertError(auth("signup", OTHER_PHONE, t, 403), "PHONE_VERIFY_REQUIRED");   // 다른 번호의 표
        assertError(auth("signup", PHONE, "not-a-real-token", 403), "PHONE_VERIFY_REQUIRED");
        clock.plus(Duration.ofMinutes(5));                                         // 5분 지남
        assertError(auth("signup", PHONE, t, 403), "PHONE_VERIFY_REQUIRED");
        assertThat(accounts()).isZero();
    }

    @Test
    void loginWithoutAccountIs401() throws Exception {
        String t = token(PHONE);
        assertError(auth("login", PHONE, t, 401), "LOGIN_FAILED");
        assertThat(accounts()).isZero();
    }

    @Test
    void nameFieldIs400() throws Exception {
        String t = token(PHONE);
        ObjectNode body = (ObjectNode) example("bad07-signup-with-name.request");
        body.put("phoneVerifyToken", t);
        MvcResult r = mvc.perform(post("/v1/auth/phone/signup").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertError(r, "BAD_REQUEST");
        assertThat(accounts()).isZero();
    }

    // ------------------------------------------------------------------ 도움

    @Autowired
    PhoneHasher hasher;

    JwtTokenIssuer jwtIssuerWithKey(String key) {
        return new JwtTokenIssuer(new com.dotori.account.token.TokenProperties("dotori-account",
                Duration.ofMinutes(15), Duration.ofDays(30), Duration.ofSeconds(10), key), hasher, db, clock);
    }

    interface Call {
        MvcResult run() throws Exception;
    }

    /** 두 요청을 같이 출발시켜 상태 번호를 모은다. */
    List<Integer> together(Call a, Call b) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<MvcResult>> fs = new ArrayList<>();
            for (Call c : List.of(a, b)) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return c.run();
                }));
            }
            go.countDown();
            List<Integer> out = new ArrayList<>();
            for (Future<MvcResult> f : fs) {
                out.add(f.get().getResponse().getStatus());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    int accounts() {
        return db.sql("SELECT count(*) FROM account").query(Integer.class).single();
    }

    String token(String phone) throws Exception {
        return verified(phone).path("phoneVerifyToken").asText();
    }

    JsonNode verified(String phone) throws Exception {
        MvcResult code = send("/v1/auth/phone/code", "{\"phoneNumber\":\"" + phone + "\",\"appVersion\":\"0.1.0\"}", 200);
        String id = json(code).path("verifyId").asText();
        return json(send("/v1/auth/phone/verify",
                "{\"verifyId\":\"" + id + "\",\"code\":\"" + sms.lastCode() + "\"}", 200));
    }

    /** ok09 · ok10 모양(번호 · 표 · 판)으로 signup · login. expect가 -1이면 상태를 검사하지 않음. */
    MvcResult auth(String which, String phone, String token, int expect) throws Exception {
        ObjectNode body = (ObjectNode) example("ok09-phone-signup.request");
        body.put("phoneNumber", phone);
        body.put("phoneVerifyToken", token);
        return send("/v1/auth/phone/" + which, mapper.writeValueAsString(body), expect);
    }

    MvcResult send(String path, String body, int expect) throws Exception {
        MvcResult r = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
        if (expect >= 0) {
            assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(expect);
        }
        return r;
    }

    JsonNode json(MvcResult r) throws Exception {
        return mapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    void assertError(MvcResult r, String code) throws Exception {
        assertThat(json(r).path("error").path("code").asText()).isEqualTo(code);
    }

    JsonNode example(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/contracts/c1/" + name + ".json")) {
            assertThat(in).as(name).isNotNull();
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
