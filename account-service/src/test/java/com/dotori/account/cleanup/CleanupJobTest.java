package com.dotori.account.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.dotori.account.TestDb;
import com.dotori.account.TestKeys;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** WBS 5.9.1.5 기간이 지난 기록 지우기. 한 번에 2줄씩 지우게 해 나눠 지우는 것까지 본다. */
@SpringBootTest(properties = {
        "dotori.phone.hmac-key=test-only-hmac-key-0123456789abcdef",
        "dotori.phone.dev-fixed-code=",
        "dotori.cleanup.batch=2"
})
@AutoConfigureMockMvc
class CleanupJobTest {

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

    @Autowired
    CleanupJob job;

    @Autowired
    JdbcClient db;

    @Autowired
    MockMvc mvc;

    @BeforeEach
    void clean() {
        db.sql("TRUNCATE refresh_token, login_method, consent_event, account, phone_code, phone_guard, phone_verify_token").update();
        db.sql("INSERT INTO account (id, status, created_at) VALUES ('acc_a', 'ACTIVE', now())").update();
    }

    @Test
    void onlyOldRowsGo() {
        for (String when : List.of("- interval '1 second'", "- interval '1 day'", "- interval '9 days'", "+ interval '1 minute'")) {
            String id = "x" + Math.abs(when.hashCode());
            db.sql("INSERT INTO phone_code VALUES (:id, 'p', 'h', now() " + when + ", NULL, now())").param("id", id).update();
            db.sql("INSERT INTO phone_verify_token VALUES (:id, 'p', 'NEW', now() " + when + ", now())").param("id", id).update();
            db.sql("INSERT INTO refresh_token (account_id, token_hash, created_at, expires_at) VALUES ('acc_a', :id, now(), now() "
                    + when + ")").param("id", id).update();
        }
        guard("old1", "now() - interval '49 hours'", "NULL");
        guard("old2", "now() - interval '3 days'", "now() - interval '1 day'");
        guard("never-sent", "NULL", "NULL");
        guard("recent", "now() - interval '47 hours'", "NULL");
        guard("blocked", "now() - interval '3 days'", "now() + interval '5 minutes'");

        job.run();

        for (String table : List.of("phone_code", "phone_verify_token", "refresh_token")) {
            assertThat(count(table)).as(table).isEqualTo(1);
            assertThat(count(table + " WHERE expires_at > now()")).as(table).isEqualTo(1);
        }
        assertThat(db.sql("SELECT trim(phone_key) FROM phone_guard ORDER BY 1").query(String.class).list())
                .containsExactly("blocked", "recent");
        assertThat(count("account")).isEqualTo(1);
    }

    /** 쓰는 중인 줄에서 멈춰 기다리지 않는다. 표 하나가 실패해도 다음 표는 지운다. */
    @Test
    void lockedRowIsSkippedAndOneFailureDoesNotStopTheRest() throws Exception {
        guard("locked", "now() - interval '3 days'", "NULL");
        guard("free", "now() - interval '3 days'", "NULL");
        db.sql("ALTER TABLE phone_code RENAME TO phone_code_away").update();
        try (var c = PG.getPostgresDatabase().getConnection(); var s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("SELECT 1 FROM account.phone_guard WHERE phone_key = 'locked' FOR UPDATE");
            job.run();
            c.rollback();
        } finally {
            db.sql("ALTER TABLE phone_code_away RENAME TO phone_code").update();
        }
        assertThat(db.sql("SELECT trim(phone_key) FROM phone_guard").query(String.class).list()).containsExactly("locked");
    }

    /** 인증번호 요청이 한도 줄을 기다리는 사이 정리 작업이 그 줄을 지워도 문자는 나간다. */
    @Test
    void codeRequestSurvivesGuardCleanup() throws Exception {
        assertThat(code()).isEqualTo(200);
        db.sql("UPDATE phone_guard SET last_sent_at = now() - interval '3 days'").update();
        try (var c = PG.getPostgresDatabase().getConnection(); var pool = Executors.newSingleThreadExecutor()) {
            c.setAutoCommit(false);
            try (var s = c.createStatement()) {
                s.execute("DELETE FROM account.phone_guard");
                var waiting = pool.submit(this::code);
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (count("pg_stat_activity WHERE wait_event_type = 'Lock'") == 0) {
                    assertThat(System.nanoTime()).isLessThan(until);
                    Thread.sleep(20);
                }
                c.commit();
                assertThat(waiting.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            }
        }
        assertThat(count("phone_guard WHERE sent_today = 1")).isEqualTo(1);
    }

    @Test
    void runsAtThreeEveryNight() throws Exception {
        var at = CleanupJob.class.getMethod("run").getAnnotation(org.springframework.scheduling.annotation.Scheduled.class);
        assertThat(at.zone()).isEqualTo("Asia/Seoul");
        var yaml = new org.springframework.core.io.ClassPathResource("application.yaml").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(yaml).contains("cron: ${ACCOUNT_CLEANUP_CRON:0 0 3 * * *}");
        var noon = java.time.ZonedDateTime.parse("2027-01-04T12:00:00+09:00");
        assertThat(CronExpression.parse("0 0 3 * * *").next(noon)).isEqualTo(java.time.ZonedDateTime.parse("2027-01-05T03:00:00+09:00"));
    }

    private int code() throws Exception {
        return mvc.perform(post("/v1/auth/phone/code").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"01000000003\",\"appVersion\":\"0.1.0\"}")).andReturn().getResponse().getStatus();
    }

    private void guard(String key, String sentAt, String blockedUntil) {
        db.sql("INSERT INTO phone_guard (phone_key, last_sent_at, blocked_until) VALUES (:k, " + sentAt + ", " + blockedUntil + ")")
                .param("k", key).update();
    }

    private long count(String from) {
        return db.sql("SELECT count(*) FROM " + from).query(Long.class).single();
    }
}
