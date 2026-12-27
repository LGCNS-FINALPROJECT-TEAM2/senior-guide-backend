package com.dotori.guide;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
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

/** 5.2.2.3 가족별 안내 격리. 시험용 동의 뷰와 로컬 AI만 사용한다. */
// 첫 로컬 HTTP 연결과 JVM 초기화가 늦어져도 동의 검사 전에 WAIT으로 끝나지 않게 한다.
@SpringBootTest(properties = {"dotori.ai.wait-budget=15s", "dotori.ai.job-deadline=25s"})
@AutoConfigureMockMvc
class FamilyConsentTest {
    private static final String FIRST = "family_test_a";
    private static final String SECOND = "family_test_b";
    private static final String INTENT = "/v1/guide/intent";
    private static final String NEXT = "/v1/guide/next";
    private static final String END = "/v1/guide/end";
    private static final WireMockServer AI = new WireMockServer(
            WireMockConfiguration.options().bindAddress("127.0.0.1").dynamicPort());
    private static EmbeddedPostgres pg;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        pg = EmbeddedPostgres.builder().start();
        AI.start();
        registry.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("dotori.auth.jwt-public-key", TestTokens::publicKeyBase64);
        registry.add("dotori.ai.intent-base-url", AI::baseUrl);
        registry.add("dotori.ai.pick-base-url", AI::baseUrl);
    }

    @AfterAll
    static void close() throws IOException {
        AI.stop();
        if (pg != null) {
            pg.close();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void prepare() throws IOException {
        jdbc.execute("DROP SCHEMA IF EXISTS account CASCADE");
        jdbc.execute("DELETE FROM guide.guide_session");
        try (var sql = getClass().getResourceAsStream("/db/test-account.sql")) {
            jdbc.execute(new String(sql.readAllBytes(), StandardCharsets.UTF_8));
        }
        for (String account : new String[] {FIRST, SECOND}) {
            jdbc.update("""
                    INSERT INTO account.consent (account_id, kind, version, agreed_at)
                    VALUES (?, 'AI_OVERSEAS_TRANSFER', 'v1', now())
                    """, account);
        }
        AI.resetAll();
        stub("/ai/v1/intent", fixture("c2/ok01-intent-new.response"));
        ObjectNode pick = fixture("c2/ok02-pick-tap.response");
        pick.put("confidence", 0.92);
        stub("/ai/v1/pick", pick);
    }

    @Test
    void eachFamilyCanUseOnlyItsOwnSession() throws Exception {
        String first = startGuiding(FIRST);
        String second = startGuiding(SECOND);
        assertThat(first).isNotEqualTo(second);
        assertThat(owner(first)).isEqualTo(FIRST);
        assertThat(owner(second)).isEqualTo(SECOND);

        AI.resetRequests();
        assertMissing(call(SECOND, INTENT, confirmation(first), 404));
        assertMissing(call(FIRST, NEXT, screen(second), 404));
        assertThat(call(SECOND, END, withSession("ok09-end", first), 200)
                .path("alreadyEnded").asBoolean()).isTrue();
        assertThat(AI.getAllServeEvents()).isEmpty();
        assertGuide(FIRST, first);
        assertGuide(SECOND, second);
    }

    @Test
    void expiredSignedTokenCannotStartOrContinueGuidance() throws Exception {
        String session = startGuiding(FIRST);
        Instant issued = Instant.now().minusSeconds(180);
        // 30초짜리 시험 토큰. 만료 후 150초가 지나 검증기의 시계 오차 허용 범위도 넘긴다.
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(FIRST).issuer("dotori-account-dev")
                .issueTime(Date.from(issued)).expirationTime(Date.from(issued.plusSeconds(30))).build();
        SignedJWT expired = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        expired.sign(new RSASSASigner(TestTokens.KEYS.getPrivate()));

        AI.resetRequests();
        assertExpired(request(expired.serialize(), INTENT, newIntent(), 401));
        assertExpired(request(expired.serialize(), NEXT, screen(session), 401));
        assertThat(AI.getAllServeEvents()).isEmpty();
        assertGuide(FIRST, session);
    }

    @Test
    void withdrawalStopsActiveNextAndNewIntentButLeavesOtherFamilyGuiding() throws Exception {
        String first = startGuiding(FIRST);
        String second = startGuiding(SECOND);
        withdrawFirst();
        assertStopped(call(FIRST, NEXT, screen(first), 200));
        assertEnded(first);
        assertMissing(call(FIRST, NEXT, screen(first), 404));
        assertStopped(call(FIRST, INTENT, newIntent(), 200));
        assertThat(AI.getAllServeEvents()).isEmpty();
        assertGuide(SECOND, second);
    }

    @Test
    void withdrawalStopsAnActiveIntentBeforeCallingAi() throws Exception {
        String session = startGuiding(FIRST);
        withdrawFirst();
        ObjectNode followUp = newIntent().put("sessionId", session);
        followUp.put("requestId", "6f0d2c1e-0005").put("utteranceId", "utt_0005");
        assertStopped(call(FIRST, INTENT, followUp, 200));
        assertEnded(session);
        assertThat(AI.getAllServeEvents()).isEmpty();
    }

    @Test
    void withdrawalBlocksGoalBasedStartWithoutAnActiveSession() throws Exception {
        withdrawFirst();
        ObjectNode body = screen("gs_missing");
        body.putObject("goal").put("task", "book_ticket").putObject("slots");
        assertStopped(call(FIRST, NEXT, body, 200));
        assertThat(AI.getAllServeEvents()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM guide.guide_session", Integer.class)).isZero();
    }

    private void withdrawFirst() {
        AI.resetRequests();
        assertThat(jdbc.update("""
                UPDATE account.consent SET withdrawn_at = now()
                WHERE account_id = ? AND kind = 'AI_OVERSEAS_TRANSFER'
                """, FIRST)).isEqualTo(1);
        assertThat(activeConsent(FIRST)).isFalse();
        assertThat(activeConsent(SECOND)).isTrue();
    }

    private boolean activeConsent(String account) {
        return jdbc.queryForObject("""
                SELECT active FROM account.consent_current
                WHERE account_id = ? AND kind = 'AI_OVERSEAS_TRANSFER'
                """, Boolean.class, account);
    }

    private String owner(String session) {
        return jdbc.queryForObject("SELECT account_id FROM guide.guide_session WHERE id = ?", String.class, session);
    }

    private void assertEnded(String session) {
        assertThat(jdbc.queryForObject("""
                SELECT end_type FROM guide.guide_session WHERE id = ? AND ended_at IS NOT NULL
                """, String.class, session)).isEqualTo("NO_AI_CONSENT");
    }

    private String startGuiding(String account) throws Exception {
        JsonNode result = call(account, INTENT, newIntent(), 200);
        assertThat(result.path("status").asText()).isEqualTo("ASK");
        String session = result.path("sessionId").asText();
        assertThat(session).isNotBlank();
        assertThat(call(account, INTENT, confirmation(session), 200).path("status").asText())
                .isEqualTo("OPEN_APP");
        return session;
    }

    private void assertGuide(String account, String session) throws Exception {
        assertThat(call(account, NEXT, screen(session), 200).path("status").asText()).isEqualTo("GUIDE");
    }

    private void assertStopped(JsonNode result) {
        assertThat(result.path("status").asText()).isEqualTo("STOP");
        assertThat(result.path("reason").asText()).isEqualTo("NO_AI_CONSENT");
        assertThat(result.hasNonNull("target")).isFalse();
    }

    private void assertMissing(JsonNode result) {
        assertThat(result.path("error").path("code").asText()).isEqualTo("SESSION_NOT_FOUND");
    }

    private void assertExpired(JsonNode result) {
        assertThat(result.path("error").path("code").asText()).isEqualTo("AUTH_EXPIRED");
    }

    private ObjectNode newIntent() throws IOException {
        return fixture("c1/ok02-intent-voice.request");
    }

    private ObjectNode confirmation(String session) throws IOException {
        return withSession("ok03-intent-yes", session);
    }

    private ObjectNode screen(String session) throws IOException {
        return withSession("ok04-next-ai", session);
    }

    private ObjectNode withSession(String example, String session) throws IOException {
        return fixture("c1/" + example + ".request").put("sessionId", session);
    }

    private ObjectNode fixture(String name) throws IOException {
        try (var input = getClass().getResourceAsStream("/contracts/" + name + ".json")) {
            return (ObjectNode) mapper.readTree(input);
        }
    }

    private void stub(String path, JsonNode response) throws IOException {
        AI.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo(path)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody(mapper.writeValueAsBytes(response))));
    }

    private JsonNode call(String account, String path, JsonNode body, int status) throws Exception {
        return request(TestTokens.token(account), path, body, status);
    }

    private JsonNode request(String token, String path, JsonNode body, int status) throws Exception {
        var response = mvc.perform(post(path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(path).isEqualTo(status);
        return mapper.readTree(response.getContentAsByteArray());
    }
}
