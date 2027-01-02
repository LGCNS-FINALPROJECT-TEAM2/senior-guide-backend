package com.dotori.guide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.dotori.guide.session.GuideSession;
import com.dotori.guide.session.SessionCleanupJob;
import com.dotori.guide.session.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** WBS 5.9.1.5 안내 30분 만료(C4 session_idle) · 끝나면 목표 비우기 · 30일 뒤 지우기. AI는 부르지 않는다. */
@SpringBootTest(properties = {"dotori.cleanup.batch=2", "dotori.ai.intent-base-url=http://127.0.0.1:1",
        "dotori.ai.pick-base-url=http://127.0.0.1:1"})
@AutoConfigureMockMvc
class SessionCleanupTest {

    private static final String ME = "acc_cleanup";
    private static EmbeddedPostgres pg;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        pg = EmbeddedPostgres.builder().start();
        registry.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("dotori.auth.jwt-public-key", TestTokens::publicKeyBase64);
    }

    @AfterAll
    static void close() throws Exception {
        pg.close();
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired SessionStore store;
    @Autowired SessionCleanupJob job;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.execute("DROP SCHEMA IF EXISTS account CASCADE");
        jdbc.execute("DELETE FROM guide.guide_session");
        try (var sql = getClass().getResourceAsStream("/db/test-account.sql")) {
            jdbc.execute(new String(sql.readAllBytes(), StandardCharsets.UTF_8));
        }
        jdbc.update("INSERT INTO account.consent (account_id, kind, version, agreed_at) VALUES (?, 'AI_OVERSEAS_TRANSFER', 'v1', now())", ME);
    }

    @Test
    void endEmptiesGoalAtOnce() throws Exception {
        String id = guiding();
        assertThat(call("end", "ok09-end", id, null).path("alreadyEnded").asBoolean()).isFalse();
        assertThat(goals()).isZero();
        assertThat(count("end_type IS NOT NULL AND ended_at IS NOT NULL")).isEqualTo(1);
    }

    @Test
    void idleOver30MinutesIsGone() throws Exception {
        String id = guiding();
        idle(id, "30 minutes 1 second");
        assertThat(call("next", "ok04-next-ai", id, null).at("/error/code").asText()).isEqualTo("SESSION_NOT_FOUND");
        assertThat(call("intent", "ok03-intent-yes", id, null).at("/error/code").asText()).isEqualTo("SESSION_NOT_FOUND");
        assertThat(call("end", "ok09-end", id, null).path("alreadyEnded").asBoolean()).isTrue();
    }

    /** 만료된 뒤에도 폰이 목표를 실어 보내면 새 세션으로 이어 간다(C1 0.9.0). */
    @Test
    void idleSessionContinuesWithGoalAsNewSession() throws Exception {
        String id = guiding();
        idle(id, "31 minutes");
        String next = call("next", "ok04-next-ai", id, "book_ticket").path("sessionId").asText();
        assertThat(next).startsWith("gs_").isNotEqualTo(id);
    }

    /** 세션을 저장하지 않는 요청도 「마지막 요청」으로 세야 안내 중에 끊기지 않는다. 남의 요청은 세지 않는다. */
    @Test
    void everyRequestKeepsSessionAlive() {
        String id = guiding();
        idle(id, "29 minutes");
        assertThat(store.find(id, "someone_else")).isEmpty();
        assertThat(count("updated_at > now() - interval '1 minute'")).isZero();
        assertThat(store.find(id, ME)).isPresent();
        assertThat(count("updated_at > now() - interval '1 minute'")).isEqualTo(1);
        assertThat(goals()).isEqualTo(1);
    }

    @Test
    void nightlyJobExpiresEmptiesAndDeletes() {
        String active = guiding();
        for (int i = 0; i < 5; i++) {
            idle(guiding(), "2 hours");
        }
        String endedBefore = guiding();   // 이 기능 전에 끝나 목표가 남은 안내
        jdbc.update("UPDATE guide.guide_session SET ended_at = now() - interval '29 days', end_type = 'COMPLETED' WHERE id = ?", endedBefore);
        for (int i = 0; i < 3; i++) {
            jdbc.update("UPDATE guide.guide_session SET ended_at = now() - interval '31 days', end_type = 'COMPLETED' WHERE id = ?", guiding());
        }
        idle(guiding(), "40 days");       // 만료된 지 30일도 지난 안내는 같은 날 지움

        job.run();

        assertThat(count("true")).isEqualTo(7);
        assertThat(count("end_type = 'EXPIRED' AND ended_at BETWEEN now() - interval '91 minutes' AND now() - interval '89 minutes'")).isEqualTo(5);
        assertThat(jdbc.queryForList("SELECT id FROM guide.guide_session WHERE goal IS NOT NULL OR resume_goal IS NOT NULL", String.class))
                .containsExactly(active);
        assertThat(store.find(active, ME)).isPresent();
    }

    private String guiding() {
        GuideSession s = store.create(ME);
        s.setGoal(Map.of("package", "com.korail.talk", "task", "book_ticket", "slots", Map.of("arrival", "부산")));
        s.setResumeGoal(Map.of("package", "com.korail.talk", "task", "book_ticket", "slots", Map.of()));
        s.setPhase(GuideSession.Phase.GUIDING);
        store.save(s);
        return s.getId();
    }

    private void idle(String id, String ago) {
        jdbc.update("UPDATE guide.guide_session SET updated_at = now() - ?::interval WHERE id = ?", ago, id);
    }

    private int goals() {
        return count("goal IS NOT NULL OR resume_goal IS NOT NULL");
    }

    private int count(String where) {
        return jdbc.queryForObject("SELECT count(*) FROM guide.guide_session WHERE " + where, Integer.class);
    }

    private JsonNode call(String path, String example, String session, String task) throws Exception {
        ObjectNode body;
        try (var in = getClass().getResourceAsStream("/contracts/c1/" + example + ".request.json")) {
            body = (ObjectNode) mapper.readTree(in);
        }
        body.put("sessionId", session);
        if (task == null) {
            body.remove("goal");
        } else {
            body.putObject("goal").put("task", task).putObject("slots");
        }
        var r = mvc.perform(post("/v1/guide/" + path).header("Authorization", "Bearer " + TestTokens.token(ME))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body))).andReturn().getResponse();
        return mapper.readTree(r.getContentAsByteArray());
    }
}
