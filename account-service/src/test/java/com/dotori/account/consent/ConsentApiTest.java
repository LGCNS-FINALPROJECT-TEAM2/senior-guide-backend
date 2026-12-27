package com.dotori.account.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.dotori.account.TestDb;
import com.dotori.account.TestKeys;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** WBS 5.2.2.4 동의 저장 · 조회(C1 /v1/account/consents, PLT-17). 계약 예시 account ok02 · ok03 · ok04 · bad01 · bad02를 그대로 보낸다. */
@SpringBootTest(properties = {
        "dotori.phone.hmac-key=test-only-hmac-key-0123456789abcdef",
        "dotori.phone.dev-fixed-code="
})
@AutoConfigureMockMvc
class ConsentApiTest {

    static final String URL = "/v1/account/consents";
    static final Path EXAMPLES = Path.of("../contracts/examples/account");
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
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JdbcClient db;

    @BeforeEach
    void twoAccounts() {
        db.sql("TRUNCATE consent_event, refresh_token, login_method, account").update();
        db.sql("INSERT INTO account (id, status, created_at) VALUES ('acc_a', 'ACTIVE', now()), ('acc_b', 'ACTIVE', now())")
                .update();
    }

    // ------------------------------------------------------------------ 저장과 조회

    @Test
    void newAccountMatchesExample() throws Exception {
        assertThat(ok(get(URL), "acc_a")).isEqualTo(example("ok03-consents-get-new.response.json"));
    }

    @Test
    void firstChoicesAreSavedAndReadBack() throws Exception {
        JsonNode saved = ok(putExample("ok02-consents-first.request.json"), "acc_a");
        assertThat(withoutTime(saved)).isEqualTo(withoutTime(example("ok02-consents-first.response.json")));
        assertThat(ok(get(URL), "acc_a")).isEqualTo(saved);
        for (JsonNode c : saved.path("consents")) {
            assertThat(OffsetDateTime.parse(c.path("updatedAt").textValue())).isNotNull();
        }
        assertThat(rows()).isEqualTo(4);
    }

    @Test
    void onlySentItemChanges() throws Exception {
        JsonNode before = ok(putExample("ok02-consents-first.request.json"), "acc_a");
        ok(put(URL).content(one("UTTERANCE_STORE", true, "2026-12-01")), "acc_a");
        JsonNode after = ok(putExample("ok04-utterance-withdraw.request.json"), "acc_a");
        assertThat(withoutTime(after)).isEqualTo(withoutTime(example("ok04-utterance-withdraw.response.json")));
        for (int i : new int[] {0, 1, 3}) {
            assertThat(after.path("consents").get(i)).isEqualTo(before.path("consents").get(i));
        }
        assertThat(rows()).isEqualTo(6);
    }

    @Test
    void sameRequestTwiceAddsNothing() throws Exception {
        JsonNode first = ok(putExample("ok02-consents-first.request.json"), "acc_a");
        assertThat(ok(putExample("ok02-consents-first.request.json"), "acc_a")).isEqualTo(first);
        assertThat(rows()).isEqualTo(4);
    }

    @Test
    void newTermsVersionIsRecordedEvenIfAnswerIsSame() throws Exception {
        ok(put(URL).content(one("AI_OVERSEAS_TRANSFER", true, "2026-12-01")), "acc_a");
        JsonNode s = ok(put(URL).content(one("AI_OVERSEAS_TRANSFER", true, "2027-01-04")), "acc_a");
        assertThat(s.path("consents").get(0).path("termsVersion").textValue()).isEqualTo("2027-01-04");
        assertThat(rows()).isEqualTo(2);
    }

    @Test
    void historyStaysAndGuideViewShowsLast() throws Exception {
        for (boolean agreed : new boolean[] {true, false, true, false}) {
            ok(put(URL).content(one("AI_OVERSEAS_TRANSFER", agreed, "2026-12-01")), "acc_a");
            assertThat(guideSees("acc_a")).containsExactly(agreed);
        }
        assertThat(rows()).isEqualTo(4);
    }

    /** 외부 AI만 꺼도 사진 선택값은 남는다. 사진을 보낼지는 보내는 쪽이 두 동의를 모두 보고 정한다(C1 ConsentType). */
    @Test
    void turningOffAiKeepsImageChoice() throws Exception {
        ok(put(URL).content(one("SCREEN_IMAGE", true, "v1")), "acc_a");
        ok(put(URL).content(one("AI_OVERSEAS_TRANSFER", true, "v1")), "acc_a");
        JsonNode s = ok(put(URL).content(one("AI_OVERSEAS_TRANSFER", false, "v1")), "acc_a");
        assertThat(s.path("consents").get(0).path("agreed").booleanValue()).isFalse();
        assertThat(s.path("consents").get(3).path("agreed").booleanValue()).isTrue();
        assertThat(guideSees("acc_a")).containsExactly(false);
    }

    @Test
    void otherAccountIsUntouched() throws Exception {
        ok(put(URL).content(one("AI_OVERSEAS_TRANSFER", true, "2026-12-01")), "acc_a");
        assertThat(ok(get(URL), "acc_b")).isEqualTo(example("ok03-consents-get-new.response.json"));
        assertThat(guideSees("acc_b")).isEmpty();
    }

    @Test
    void sameRequestAtTheSameTimeAddsOneRow() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<JsonNode>> all = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                all.add(pool.submit(() -> {
                    go.await();
                    return ok(put(URL).content(one("AI_OVERSEAS_TRANSFER", true, "2026-12-01")), "acc_a");
                }));
            }
            go.countDown();
            for (var f : all) {
                assertThat(f.get()).isEqualTo(all.get(0).get());
            }
        }
        assertThat(rows()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 잘못된 요청: 400이고 한 줄도 안 늘어남

    @ParameterizedTest
    @ValueSource(strings = {"bad01-consent-unknown-type.request.json", "bad02-consents-empty.request.json"})
    void badExamples(String file) throws Exception {
        expectError(putExample(file), "acc_a", 400, "BAD_REQUEST");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "{", "null", "[]", "{}", "{'consents':null}", "{'consents':{}}", "{'consents':[null]}",
            "{'consents':[{'type':'ROUTE_SHARE','termsVersion':'v1'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':null,'termsVersion':'v1'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':'true','termsVersion':'v1'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':1,'termsVersion':'v1'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false,'termsVersion':''}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false,'termsVersion':20261201}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false,'termsVersion':'a\\u0000b'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false,'termsVersion':'123456789012345678901234567890123'}]}",
            "{'consents':[{'type':0,'agreed':false,'termsVersion':'v1'}]}",
            "{'consents':[{'agreed':false,'termsVersion':'v1'}]}",
            // 같은 항목 두 번, 그리고 앞 항목은 맞고 뒤 항목이 틀림 → 앞 항목도 저장 안 함
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false,'termsVersion':'v1'},{'type':'ROUTE_SHARE','agreed':true,'termsVersion':'v1'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false,'termsVersion':'v1'},{'type':'MARKETING','agreed':true,'termsVersion':'v1'}]}",
            // 같은 칸이 두 번: 그냥 읽으면 뒤 값만 남아 어느 쪽이 어르신의 선택인지 모른 채 저장된다(#52 리뷰)
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false,'agreed':true,'termsVersion':'v1'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':true,'agreed':true,'termsVersion':'v1'}]}",
            "{'consents':[{'type':'SCREEN_IMAGE','type':'ROUTE_SHARE','agreed':true,'termsVersion':'v1'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':true,'termsVersion':'v1','termsVersion':'v2'}]}",
            "{'consents':[{'type':'ROUTE_SHARE','agreed':false,'termsVersion':'v1'}],'consents':[{'type':'ROUTE_SHARE','agreed':true,'termsVersion':'v1'}]}"
    })
    void wrongShapes(String body) throws Exception {
        expectError(put(URL).content(body.replace('\'', '"')), "acc_a", 400, "BAD_REQUEST");
    }

    // ------------------------------------------------------------------ 출입증

    @Test
    void wrongTokensAre401() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        Instant later = Instant.now().plusSeconds(900);
        JWSSigner mine = new RSASSASigner(TestKeys.KEYS.getPrivate());
        String[] headers = {
                null,
                "Bearer not-a-token",
                "Bearer " + token("acc_a", Instant.now().minusSeconds(120), JWSAlgorithm.RS256, mine),
                "Bearer " + token("acc_a", later, JWSAlgorithm.RS256, new RSASSASigner(g.generateKeyPair().getPrivate())),
                "Bearer " + token("acc_a", later, JWSAlgorithm.HS256, new MACSigner(TestKeys.publicKey().getEncoded())),
                "Bearer " + token(null, later, JWSAlgorithm.RS256, mine),
                "Bearer " + token("acc_none", later, JWSAlgorithm.RS256, mine)
        };
        for (String h : headers) {
            for (var req : List.of(get(URL), put(URL).content(one("AI_OVERSEAS_TRANSFER", true, "v1")))) {
                expectErrorWithHeader(req, h, 401, "AUTH_EXPIRED");
            }
        }
    }

    @Test
    void deletedAccountIs401() throws Exception {
        db.sql("UPDATE account SET status = 'DELETED', deleted_at = now() WHERE id = 'acc_a'").update();
        expectError(get(URL), "acc_a", 401, "AUTH_EXPIRED");
        expectError(put(URL).content(one("AI_OVERSEAS_TRANSFER", true, "v1")), "acc_a", 401, "AUTH_EXPIRED");
    }

    @Test
    void loginStaysOpenEvenWithExpiredToken() throws Exception {
        String expired = token("acc_a", Instant.now().minusSeconds(120), JWSAlgorithm.RS256,
                new RSASSASigner(TestKeys.KEYS.getPrivate()));
        var res = mvc.perform(post("/v1/auth/phone/code").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + expired)
                .content("{\"phoneNumber\":\"01000000000\",\"appVersion\":\"0.1.0\"}")).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(mvc.perform(get("/actuator/health")).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ 작은 도움들

    private JsonNode ok(MockHttpServletRequestBuilder req, String account) throws Exception {
        MvcResult r = send(req, bearer(account));
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(r.getResponse().getHeader("X-Trace-Id")).isNotBlank();
        return mapper.readTree(r.getResponse().getContentAsByteArray());
    }

    private void expectError(MockHttpServletRequestBuilder req, String account, int status, String code) throws Exception {
        expectErrorWithHeader(req, bearer(account), status, code);
    }

    private void expectErrorWithHeader(MockHttpServletRequestBuilder req, String auth, int status, String code)
            throws Exception {
        var res = send(req, auth).getResponse();
        assertThat(res.getStatus()).as(auth).isEqualTo(status);
        JsonNode body = mapper.readTree(res.getContentAsByteArray());
        assertThat(body.path("error").path("code").textValue()).isEqualTo(code);
        assertThat(body.path("traceId").textValue()).isEqualTo(res.getHeader("X-Trace-Id"));
        assertThat(rows()).isZero();
    }

    private MvcResult send(MockHttpServletRequestBuilder req, String auth) throws Exception {
        if (auth != null) {
            req.header("Authorization", auth);
        }
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON)).andReturn();
    }

    private static String bearer(String account) throws Exception {
        return "Bearer " + token(account, Instant.now().plusSeconds(900), JWSAlgorithm.RS256,
                new RSASSASigner(TestKeys.KEYS.getPrivate()));
    }

    private static String token(String sub, Instant exp, JWSAlgorithm alg, JWSSigner signer) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(alg),
                new JWTClaimsSet.Builder().subject(sub).expirationTime(Date.from(exp)).build());
        jwt.sign(signer);
        return jwt.serialize();
    }

    private MockHttpServletRequestBuilder putExample(String file) throws Exception {
        return put(URL).content(Files.readAllBytes(EXAMPLES.resolve(file)));
    }

    private JsonNode example(String file) throws Exception {
        return mapper.readTree(Files.readAllBytes(EXAMPLES.resolve(file)));
    }

    private static JsonNode withoutTime(JsonNode state) {
        JsonNode copy = state.deepCopy();
        copy.path("consents").forEach(c -> ((com.fasterxml.jackson.databind.node.ObjectNode) c).remove("updatedAt"));
        return copy;
    }

    private static String one(String type, boolean agreed, String version) {
        return "{\"consents\":[{\"type\":\"%s\",\"agreed\":%s,\"termsVersion\":\"%s\"}]}".formatted(type, agreed, version);
    }

    private long rows() {
        return db.sql("SELECT count(*) FROM consent_event").query(Long.class).single();
    }

    /** 안내 서비스 ConsentReader와 같은 질의. */
    private List<Boolean> guideSees(String account) {
        return db.sql("SELECT active FROM account.consent_current WHERE account_id = :a AND kind = 'AI_OVERSEAS_TRANSFER'")
                .param("a", account).query(Boolean.class).list();
    }
}
