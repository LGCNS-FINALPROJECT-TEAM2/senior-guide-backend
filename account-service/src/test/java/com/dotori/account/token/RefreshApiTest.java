package com.dotori.account.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.dotori.account.TestDb;
import com.dotori.account.TestKeys;
import com.dotori.account.phone.PhoneHasher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** WBS 5.9.1.1 표 바꿔 주기 · 10초 유예 · 도난 감지 · 이 폰만 로그아웃(C1 /v1/auth/refresh · logout). 진짜 DB와 진짜 발급기. */
@SpringBootTest(properties = {
        "dotori.phone.hmac-key=test-only-hmac-key-0123456789abcdef",
        "dotori.phone.dev-fixed-code="
})
@AutoConfigureMockMvc
class RefreshApiTest {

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
        volatile Instant now = Instant.parse("2027-01-04T01:00:00Z");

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

    @TestConfiguration
    static class TestBeans {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient db;

    @Autowired
    TokenIssuer issuer;

    @Autowired
    RefreshService service;

    @Autowired
    PhoneHasher hasher;

    @BeforeEach
    void clean() {
        db.sql("TRUNCATE refresh_token, login_method, consent_event, account").update();
        for (String id : List.of("acc_a", "acc_b")) {
            db.sql("INSERT INTO account (id, status, created_at) VALUES (:id, 'ACTIVE', now())").param("id", id).update();
        }
    }

    // ------------------------------------------------------------------ 바꿔 주기

    @Test
    void renewsAndOldTokenIsReplaced() throws Exception {
        String first = login("acc_a");
        clock.plus(Duration.ofMinutes(5));
        JsonNode r = ok(first);
        List<String> names = new ArrayList<>();
        r.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyInAnyOrder("accountId", "accessToken", "refreshToken", "expiresIn");
        assertThat(r.path("accountId").asText()).isEqualTo("acc_a");
        assertThat(r.path("expiresIn").asLong()).isEqualTo(900);
        String second = r.path("refreshToken").asText();
        assertThat(second).isNotEqualTo(first);

        clock.plus(Duration.ofMinutes(20));
        assertThat(ok(second).path("refreshToken").asText()).isNotIn(first, second);
        assertThat(count("SELECT count(DISTINCT session_id) FROM refresh_token")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 5_000, 10_000})
    void resendWithinGraceGetsSameAnswer(long ms) throws Exception {
        String first = login("acc_a");
        JsonNode r = ok(first);
        clock.plus(Duration.ofMillis(ms));
        assertThat(ok(first)).isEqualTo(r);
        assertThat(count("SELECT count(*) FROM refresh_token")).isEqualTo(2);
    }

    @Test
    void reuseAfterGraceCutsEveryPhoneOfThatAccountOnly() throws Exception {
        String phone1 = login("acc_a");
        String phone2 = login("acc_a");
        String other = login("acc_b");
        String next = ok(phone1).path("refreshToken").asText();
        clock.plus(Duration.ofMillis(10_001));

        invalid(phone1);
        invalid(next);
        invalid(phone2);
        ok(other);
        assertThat(count("SELECT count(*) FROM refresh_token WHERE account_id = 'acc_a' AND (revoked_at IS NULL OR reply_cipher IS NOT NULL)")).isZero();
    }

    /** 유예는 도착한 때로 잰다: 9.9초에 도착해 잠금을 기다리다 11초에 처리돼도 같은 답. */
    @Test
    void graceCountsFromArrivalNotFromLockEnd() throws Exception {
        String first = login("acc_a");
        JsonNode r = ok(first);
        clock.plus(Duration.ofMillis(9_900));
        try (Connection c = PG.getPostgresDatabase().getConnection(); var pool = Executors.newFixedThreadPool(1)) {
            c.setAutoCommit(false);
            try (var s = c.createStatement()) {
                s.execute("SELECT id FROM account.account WHERE id = 'acc_a' FOR UPDATE");
            }
            Future<MvcResult> waiting = pool.submit(() -> send("refresh", first));
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (count("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'") == 0) {
                assertThat(System.nanoTime()).isLessThan(until);
                Thread.sleep(20);
            }
            clock.plus(Duration.ofMillis(1_100));
            service.dropOldReplies();
            c.rollback();
            MvcResult res = waiting.get(10, TimeUnit.SECONDS);
            assertThat(res.getResponse().getStatus()).isEqualTo(200);
            assertThat(json(res)).isEqualTo(r);
        }
    }

    @Test
    void simultaneousRequestsIssueOnce() throws Exception {
        String first = login("acc_a");
        int n = 8;
        List<Future<MvcResult>> fs = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(n)) {
            CountDownLatch go = new CountDownLatch(1);
            for (int i = 0; i < n; i++) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return send("refresh", first);
                }));
            }
            go.countDown();
            JsonNode same = null;
            for (var f : fs) {
                MvcResult r = f.get(20, TimeUnit.SECONDS);
                assertThat(r.getResponse().getStatus()).isEqualTo(200);
                same = same == null ? json(r) : same;
                assertThat(json(r)).isEqualTo(same);
            }
        }
        assertThat(count("SELECT count(*) FROM refresh_token")).isEqualTo(2);
    }

    @Test
    void expiredUnknownAndDeletedAreInvalid() throws Exception {
        invalid("never-issued");
        String t = login("acc_a");
        db.sql("UPDATE account SET status = 'DELETED' WHERE id = 'acc_a'").update();
        invalid(t);
        String b = login("acc_b");
        clock.plus(Duration.ofDays(30));
        invalid(b);
    }

    /** 유예 안이라도 그 사이 탈퇴했으면 방금 준 답을 다시 주지 않는다(C1 확인 순서 ①). */
    @Test
    void deletedWithinGraceIsInvalid() throws Exception {
        String t = login("acc_a");
        ok(t);
        db.sql("UPDATE account SET status = 'DELETED' WHERE id = 'acc_a'").update();
        clock.plus(Duration.ofSeconds(5));
        invalid(t);
    }

    // ------------------------------------------------------------------ 로그아웃

    @Test
    void logoutCutsThisPhoneOnly() throws Exception {
        String phone1 = login("acc_a");
        String phone2 = login("acc_a");
        String next = ok(phone1).path("refreshToken").asText();
        clock.plus(Duration.ofSeconds(2));
        logout(next);
        clock.plus(Duration.ofSeconds(3));
        invalid(phone1);   // 유예 안이지만 세션이 끝남
        invalid(next);
        clock.plus(Duration.ofSeconds(60));
        invalid(phone1);   // 로그아웃한 폰의 옛 표가 늦게 와도 다른 폰은 그대로
        ok(phone2);
    }

    @Test
    void logoutWithOldTokenCutsTheSessionAndRepeatsQuietly() throws Exception {
        String t = login("acc_a");
        String next = ok(t).path("refreshToken").asText();
        logout(t);
        logout(t);
        logout("never-issued");
        invalid(next);
    }

    // ------------------------------------------------------------------ 저장 · 모양

    @Test
    void replyIsLockedInDbAndDroppedAfterGrace() throws Exception {
        String t = login("acc_a");
        JsonNode r = ok(t);
        byte[] locked = db.sql("SELECT reply_cipher FROM refresh_token WHERE reply_cipher IS NOT NULL")
                .query((rs, i) -> rs.getBytes(1)).single();
        assertThat(new String(locked, StandardCharsets.ISO_8859_1))
                .doesNotContain(r.path("refreshToken").asText()).doesNotContain(r.path("accessToken").asText());
        clock.plus(Duration.ofSeconds(21));
        service.dropOldReplies();
        assertThat(count("SELECT count(*) FROM refresh_token WHERE reply_cipher IS NOT NULL")).isZero();
    }

    /** V5 전에 나간 표 · 앞 버전 서버가 넣은 표(새 칸 없음)도 바꿔 준다. */
    @Test
    void tokenSavedByOlderServerStillRenews() throws Exception {
        for (String raw : List.of("old-1", "old-2")) {
            db.sql("INSERT INTO refresh_token (account_id, token_hash, created_at, expires_at) VALUES ('acc_a', :h, :n, :e)")
                    .param("h", hasher.refreshHash(raw)).param("n", clock.now.atOffset(ZoneOffset.UTC))
                    .param("e", clock.now.plus(Duration.ofDays(30)).atOffset(ZoneOffset.UTC)).update();
        }
        logout("old-1");
        ok("old-2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"refreshToken\":\"\"}", "{\"refreshToken\":null}", "not json"})
    void wrongShapeIs400(String body) throws Exception {
        for (String path : List.of("refresh", "logout")) {
            MvcResult r = mvc.perform(post("/v1/auth/" + path).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            assertThat(json(r).at("/error/code").asText()).isEqualTo("BAD_REQUEST");
        }
    }

    // ------------------------------------------------------------------ 도움

    String login(String accountId) {
        return issuer.issue(accountId).refreshToken();
    }

    JsonNode ok(String token) throws Exception {
        MvcResult r = send("refresh", token);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return json(r);
    }

    void invalid(String token) throws Exception {
        MvcResult r = send("refresh", token);
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(json(r).at("/error/code").asText()).isEqualTo("REFRESH_INVALID");
    }

    void logout(String token) throws Exception {
        MvcResult r = send("logout", token);
        assertThat(r.getResponse().getStatus()).isEqualTo(204);
        assertThat(r.getResponse().getContentAsString()).isEmpty();
    }

    MvcResult send(String path, String token) throws Exception {
        return mvc.perform(post("/v1/auth/" + path).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("refreshToken", token)))).andReturn();
    }

    JsonNode json(MvcResult r) throws Exception {
        return mapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    long count(String sql) {
        return db.sql(sql).query(Long.class).single();
    }
}
