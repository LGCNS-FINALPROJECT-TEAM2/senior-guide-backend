package com.dotori.account.withdraw;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.dotori.account.TestDb;
import com.dotori.account.TestKeys;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** WBS 5.9.1.4 탈퇴(C1 DELETE /v1/account). 휴대폰 가입부터 탈퇴 · 다시 가입까지 진짜 주소와 진짜 DB로 부른다. */
@SpringBootTest(properties = {
        "dotori.phone.hmac-key=test-only-hmac-key-0123456789abcdef",
        "dotori.phone.dev-fixed-code=000000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WithdrawApiTest {

    static final EmbeddedPostgres PG = TestDb.start();
    static final String ME = "01000000001";
    static final String OTHER = "01000000002";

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
        volatile Instant now = Instant.now();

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

    @TestConfiguration
    static class TestBeans {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    record User(String id, String access, String refresh) {}

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient db;

    @BeforeEach
    void clean() {
        db.sql("DROP TRIGGER IF EXISTS stop_delete ON refresh_token").update();
        db.sql("TRUNCATE refresh_token, login_method, consent_event, account, phone_code, phone_guard, phone_verify_token").update();
        clock.now = Instant.now();
    }

    @Test
    void withdrawClearsLoginAndTokensAtOnce() throws Exception {
        User me = signup(ME);
        User other = signup(OTHER);
        verified(ME);   // 아직 안 쓴 번호 확인 표
        later();
        code(ME);       // 아직 안 쓴 인증번호

        assertThat(withdraw(me)).isEqualTo(204);

        assertThat(count("login_method WHERE account_id = '" + me.id() + "'")).isZero();
        assertThat(count("refresh_token WHERE account_id = '" + me.id() + "'")).isZero();
        assertThat(count("phone_code")).isEqualTo(1);           // 남은 것은 다른 사람 것
        assertThat(count("phone_verify_token")).isEqualTo(1);
        assertThat(count("account WHERE id = '" + me.id() + "' AND status = 'DELETED' AND deleted_at IS NOT NULL")).isEqualTo(1);
        expect(call(post("/v1/auth/refresh"), null, Map.of("refreshToken", me.refresh())), 401, "REFRESH_INVALID");
        assertThat(call(post("/v1/auth/refresh"), null, Map.of("refreshToken", other.refresh())).getResponse().getStatus())
                .isEqualTo(200);
    }

    /** 안내 서비스가 읽는 뷰에서 외부 AI 동의가 꺼져야 남은 출입증으로도 안내가 멈춘다. */
    @Test
    void withdrawTurnsOffEveryConsentAndOldTokenCannotTurnItOn() throws Exception {
        User me = signup(ME);
        User other = signup(OTHER);
        for (User u : List.of(me, other)) {
            assertThat(consent(u, "AI_OVERSEAS_TRANSFER").getResponse().getStatus()).isEqualTo(200);
        }

        withdraw(me);

        assertThat(count("consent_current WHERE active AND account_id = '" + me.id() + "'")).isZero();
        // 고른 적 없이 기본으로 켜진 경로 공유도 「끔」 줄이 남는다
        assertThat(count("consent_current WHERE kind = 'ROUTE_SHARE' AND NOT active AND account_id = '" + me.id() + "'")).isEqualTo(1);
        assertThat(count("consent_event WHERE kind = 'UTTERANCE_STORE'")).isZero();
        expect(consent(me, "AI_OVERSEAS_TRANSFER"), 401, "AUTH_EXPIRED");
        assertThat(count("consent_current WHERE active AND account_id = '" + me.id() + "'")).isZero();
        assertThat(count("consent_current WHERE active AND account_id = '" + other.id() + "'")).isEqualTo(1);
    }

    @Test
    void repeatedAndUnknownAccountAre204() throws Exception {
        User me = signup(ME);
        withdraw(me);
        long events = count("consent_event");
        String first = db.sql("SELECT deleted_at::text FROM account").query(String.class).single();
        later();
        assertThat(withdraw(me)).isEqualTo(204);
        assertThat(count("consent_event")).isEqualTo(events);
        assertThat(db.sql("SELECT deleted_at::text FROM account").query(String.class).single()).isEqualTo(first);
        db.sql("TRUNCATE account CASCADE").update();   // 정리 작업이 계정 줄까지 지운 뒤
        assertThat(withdraw(me)).isEqualTo(204);
    }

    @Test
    void needsAccessToken() throws Exception {
        User me = signup(ME);
        expect(call(delete("/v1/account"), null, null), 401, "AUTH_EXPIRED");
        expect(call(delete("/v1/account"), me.refresh(), null), 401, "AUTH_EXPIRED");
        assertThat(count("account WHERE status = 'ACTIVE'")).isEqualTo(1);
    }

    /** 같은 번호로 다시 가입하면 새 계정이고 옛 동의를 이어받지 않는다. 하루 5통 한도는 이어진다. */
    @Test
    void samePhoneGetsNewAccountButKeepsDailyLimit() throws Exception {
        User me = signup(ME);
        consent(me, "AI_OVERSEAS_TRANSFER");
        withdraw(me);
        later();
        User again = signup(ME);
        assertThat(again.id()).isNotEqualTo(me.id());
        assertThat(count("consent_event WHERE account_id = '" + again.id() + "'")).isZero();
        assertThat(db.sql("SELECT sent_today FROM phone_guard").query(Integer.class).single()).isEqualTo(2);
    }

    /** 중간에 실패하면 하나도 안 지워진다. 동의만 꺼지고 로그인은 남는 어중간한 상태가 없어야 한다. */
    @Test
    void failureInTheMiddleChangesNothing() throws Exception {
        User me = signup(ME);
        consent(me, "AI_OVERSEAS_TRANSFER");
        db.sql("CREATE OR REPLACE FUNCTION stop_delete() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''no''; END'").update();
        db.sql("CREATE TRIGGER stop_delete BEFORE DELETE ON refresh_token EXECUTE FUNCTION stop_delete()").update();
        assertThat(withdraw(me)).isGreaterThanOrEqualTo(500);
        assertThat(count("account WHERE status = 'ACTIVE'")).isEqualTo(1);
        assertThat(count("login_method")).isEqualTo(1);
        assertThat(count("consent_current WHERE active")).isEqualTo(1);
        db.sql("DROP TRIGGER stop_delete ON refresh_token").update();
        assertThat(withdraw(me)).isEqualTo(204);
    }

    /** 인증번호를 확인하려고 기다리는 사이 탈퇴가 그 번호를 지움 → 500이 아니라 「다시 받기」(401 VERIFY_EXPIRED). */
    @Test
    void codeRemovedWhileVerifyWaitsIsExpired() throws Exception {
        User me = signup(ME);
        later();
        String verifyId = code(ME);
        try (var c = PG.getPostgresDatabase().getConnection(); var pool = Executors.newSingleThreadExecutor()) {
            c.setAutoCommit(false);
            try (var s = c.createStatement()) {
                s.execute("SELECT 1 FROM account.phone_guard FOR UPDATE");
                var verify = pool.submit(() -> call(post("/v1/auth/phone/verify"), null, Map.of("verifyId", verifyId, "code", "000000")));
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (count("pg_stat_activity WHERE wait_event_type = 'Lock'") == 0) {
                    assertThat(System.nanoTime()).isLessThan(until);
                    Thread.sleep(20);
                }
                s.execute("DELETE FROM account.phone_code");   // 탈퇴가 하는 일
                c.commit();
                expect(verify.get(10, TimeUnit.SECONDS), 401, "VERIFY_EXPIRED");
            }
        }
        assertThat(withdraw(me)).isEqualTo(204);
    }

    /** 로그인 · 갱신 · 동의 · 탈퇴가 한꺼번에 와도 서로 막히지 않고, 끝나면 살아 있는 표와 동의가 없다. */
    @RepeatedTest(15)
    void racingRequestsLeaveNothingAlive() throws Exception {
        User me = signup(ME);
        later();
        String ticket = verified(ME);
        var body = Map.of("phoneNumber", ME, "phoneVerifyToken", ticket, "appVersion", "0.1.0");
        List<Callable<MvcResult>> calls = List.of(
                () -> call(post("/v1/auth/phone/login"), null, body),
                () -> call(post("/v1/auth/refresh"), null, Map.of("refreshToken", me.refresh())),
                () -> consent(me, "AI_OVERSEAS_TRANSFER"),
                () -> call(delete("/v1/account"), me.access(), null),
                () -> call(delete("/v1/account"), me.access(), null));
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(calls.size())) {
            var jobs = calls.stream().map(c -> pool.submit(() -> {
                go.await();
                return c.call();
            })).toList();
            go.countDown();
            for (var j : jobs) {
                assertThat(j.get(20, TimeUnit.SECONDS).getResponse().getStatus()).isIn(200, 204, 401, 403);
            }
        }
        assertThat(count("account WHERE status = 'ACTIVE'")).isZero();
        assertThat(count("login_method")).isZero();
        assertThat(count("refresh_token")).isZero();
        assertThat(count("consent_current WHERE active")).isZero();
    }

    // ------------------------------------------------------------------ 도움

    void later() {
        clock.now = clock.now.plus(Duration.ofSeconds(61));
    }

    String code(String phone) throws Exception {
        return ok(call(post("/v1/auth/phone/code"), null, Map.of("phoneNumber", phone, "appVersion", "0.1.0")))
                .path("verifyId").asText();
    }

    String verified(String phone) throws Exception {
        if (count("phone_guard WHERE last_sent_at IS NOT NULL") > 0) {
            later();
        }
        return ok(call(post("/v1/auth/phone/verify"), null, Map.of("verifyId", code(phone), "code", "000000")))
                .path("phoneVerifyToken").asText();
    }

    User signup(String phone) throws Exception {
        JsonNode r = ok(call(post("/v1/auth/phone/signup"), null,
                Map.of("phoneNumber", phone, "phoneVerifyToken", verified(phone), "appVersion", "0.1.0")));
        return new User(r.path("accountId").asText(), r.path("accessToken").asText(), r.path("refreshToken").asText());
    }

    MvcResult consent(User u, String type) throws Exception {
        return call(put("/v1/account/consents"), u.access(),
                Map.of("consents", List.of(Map.of("type", type, "agreed", true, "termsVersion", "2026-12-04"))));
    }

    int withdraw(User u) throws Exception {
        MvcResult r = call(delete("/v1/account"), u.access(), null);
        if (r.getResponse().getStatus() == 204) {
            assertThat(r.getResponse().getContentAsString()).isEmpty();
            assertThat(r.getResponse().getHeader("X-Trace-Id")).isNotBlank();
        }
        return r.getResponse().getStatus();
    }

    MvcResult call(MockHttpServletRequestBuilder req, String bearer, Object body) throws Exception {
        if (bearer != null) {
            req.header("Authorization", "Bearer " + bearer);
        }
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        }
        return mvc.perform(req).andReturn();
    }

    JsonNode ok(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsByteArray());
    }

    void expect(MvcResult r, int status, String code) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(status);
        assertThat(mapper.readTree(r.getResponse().getContentAsByteArray()).at("/error/code").asText()).isEqualTo(code);
    }

    long count(String from) {
        return db.sql("SELECT count(*) FROM " + from).query(Long.class).single();
    }
}
