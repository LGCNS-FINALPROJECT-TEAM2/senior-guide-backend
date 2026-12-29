package com.dotori.guide;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 확인 뒤 짚기(C1 CONFIRM · 화면 313, 해원님 12/23 완료 기준 4개).
 * 켠 상태에서만 본다. 끈 상태(기본)는 ConfirmFlowTest의 「돈이 걸린 버튼은 강조 안 함」이 그대로 지킨다.
 */
@SpringBootTest(properties = {
        "dotori.ai.wait-budget=1s",
        "dotori.ai.job-deadline=4s",
        "dotori.ai.retry-after=3s",
        "dotori.guide.confirm-money-buttons=true",
        "dotori.guide.confirm-ttl=2s"
})
@AutoConfigureMockMvc
class ConfirmFlowTest {

    static final EmbeddedPostgres PG = startPostgres();
    static final WireMockServer AI = new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final AtomicInteger SEQ = new AtomicInteger();

    static {
        AI.start();
    }

    static EmbeddedPostgres startPostgres() {
        try {
            EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
            try (var c = pg.getPostgresDatabase().getConnection(); var st = c.createStatement();
                 InputStream in = ConfirmFlowTest.class.getResourceAsStream("/db/test-account.sql")) {
                st.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            return pg;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> PG.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("dotori.auth.jwt-public-key", TestTokens::publicKeyBase64);
        r.add("dotori.ai.intent-base-url", AI::baseUrl);
        r.add("dotori.ai.pick-base-url", AI::baseUrl);
    }

    @AfterAll
    static void stop() throws IOException {
        AI.stop();
        PG.close();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JdbcTemplate jdbc;

    /** 시험마다 동의한 새 계정(다른 시험의 동의 바꾸기와 섞이지 않게). */
    String account;

    @BeforeEach
    void setUp() {
        AI.resetAll();
        account = "acc_confirm_" + SEQ.incrementAndGet();
        jdbc.update("INSERT INTO account.consent (account_id, kind, version, agreed_at) "
                + "VALUES (?, 'AI_OVERSEAS_TRANSFER', 'v1', now())", account);
    }

    // ---------- 1 · 2. 먼저 묻고, 「네」 + 그대로면 한 번 짚음 ----------

    @ParameterizedTest
    @ValueSource(strings = {"예매", "바로 예매", "알뜰배달 주문하기"})
    void asksFirstThenGuidesOnce(String label) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", label, "12월 5일"));
        assertAsked(asked, label);
        assertThat(asked.has("reason")).isFalse();
        AI.resetRequests();

        ObjectNode yes = answer(screen(sid, "2", label, "12월 5일"), asked, "YES");
        JsonNode r = call(NEXT, yes);
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("tapPolicy").asText()).isEqualTo("CONFIRM_THEN_GUIDE");
        assertThat(r.path("confirmedId").asText()).isEqualTo(confirmId(asked));
        assertThat(r.path("target").path("idx").asInt()).isEqualTo(3);
        assertThat(r.path("timing").path("aiMs").asLong()).isZero();
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));

        // 다시 보낸 요청과 WAIT 재조회는 같은 답, 대답을 두 번 받지 않음
        assertThat(call(NEXT, yes)).isEqualTo(r);
        ObjectNode waiting = screen(sid, "2", label, "12월 5일");
        waiting.put("requestId", "req_w").put("stuck", "WAITING");
        JsonNode w = call(NEXT, waiting);
        assertThat(w.path("status").asText()).isEqualTo("GUIDE");
        assertThat(w.path("confirmedId").asText()).isEqualTo(confirmId(asked));
        assertThat(w.path("requestId").asText()).isEqualTo("req_w");
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));

        // 쓴 번호를 새 요청으로 다시 보내면 처음처럼 물음
        JsonNode again = call(NEXT, answer(screen(sid, "3", label, "12월 5일"), asked, "YES"));
        assertAsked(again, label);
        assertThat(confirmId(again)).isNotEqualTo(confirmId(asked));
    }

    /** 버튼 번호가 달라져도 새 화면의 번호로 짚음. */
    @Test
    void guidesWithNewScreenNumber() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        ObjectNode moved = screen(sid, "2", "예매", "12월 5일");
        button(moved).put("idx", 42);
        JsonNode r = call(NEXT, answer(moved, asked, "YES"));
        assertThat(r.path("status").asText()).isEqualTo("GUIDE");
        assertThat(r.path("target").path("idx").asInt()).isEqualTo(42);
    }

    // ---------- 3. 바뀌었으면 새 번호로 다시 물음 ----------

    @ParameterizedTest
    @ValueSource(strings = {"date", "goal", "app", "disabled"})
    void changedScreenAsksAgain(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        ObjectNode later = screen(sid, "2", "예매", "date".equals(what) ? "12월 6일" : "12월 5일");
        switch (what) {
            case "goal" -> jdbc.update("UPDATE guide.guide_session SET goal = jsonb_set(goal::jsonb, '{slots}', "
                    + "'{\"arrival\":\"부산\"}') WHERE id = ?", sid);
            case "app" -> ((ObjectNode) later.path("app")).put("package", "com.other.app");
            case "disabled" -> button(later).put("enabled", false);
            default -> { }
        }
        JsonNode r = call(NEXT, answer(later, asked, "YES"));
        assertThat(r.path("status").asText()).isNotEqualTo("GUIDE");
        assertThat(r.has("confirmedId")).isFalse();
        if ("disabled".equals(what)) {
            assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
            return;
        }
        assertAsked(r, "예매");
        assertThat(r.path("reason").asText()).isEqualTo("CONFIRM_CHANGED");
        assertThat(confirmId(r)).isNotEqualTo(confirmId(asked));
        // 새 번호로 「네」 하면 짚음
        ObjectNode same = later.deepCopy();
        same.put("requestId", "req_3").put("snapshotId", "snap_3");
        assertThat(call(NEXT, answer(same, r, "YES")).path("confirmedId").asText()).isEqualTo(confirmId(r));
    }

    @Test
    void changedAmountIsSaid() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "알뜰배달 주문하기", "결제예정금액10,400원"));
        assertThat(asked.path("confirm").path("amount").asText()).isEqualTo("10,400원");
        assertThat(asked.path("confirm").path("say").asText()).startsWith("10,400원 주문하기 버튼이에요");
        JsonNode r = call(NEXT, answer(screen(sid, "2", "알뜰배달 주문하기", "결제예정금액12,400원"), asked, "YES"));
        assertAsked(r, "알뜰배달 주문하기");
        assertThat(r.path("confirm").path("say").asText()).startsWith("금액이 바뀌었어요. 12,400원");
    }

    /** 바뀐 화면을 AI가 늦게 봐도(WAIT) 재조회 답은 CONFIRM_CHANGED. */
    @Test
    void changedScreenWithSlowAiStillSaysChanged() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        AI.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(200).withFixedDelay(1500)
                .withHeader("Content-Type", "application/json").withBody(mapper.writeValueAsBytes(tap(0.95)))));
        ObjectNode later = screen(sid, "2", "예매", "12월 6일");
        assertThat(call(NEXT, answer(later, asked, "YES")).path("status").asText()).isEqualTo("WAIT");
        later.remove("confirmation");
        later.put("requestId", "req_w").put("stuck", "WAITING");
        JsonNode r = call(NEXT, later);
        assertAsked(r, "예매");
        assertThat(r.path("reason").asText()).isEqualTo("CONFIRM_CHANGED");
    }

    /** 유효 시간이 지난 「네」 · 모르는 번호 · 앱이 다시 켜져 대답이 없는 요청은 처음처럼 물음. */
    @ParameterizedTest
    @ValueSource(strings = {"expired", "unknown", "restarted"})
    void staleYesIsNotUsed(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        ObjectNode later = screen(sid, "2", "예매", "12월 5일");
        if ("expired".equals(what)) {
            Thread.sleep(2100);
        }
        if (!"restarted".equals(what)) {
            answer(later, asked, "YES");
        }
        if ("unknown".equals(what)) {
            ((ObjectNode) later.path("confirmation")).put("confirmId", "cf_unknown");
        }
        JsonNode r = call(NEXT, later);
        assertAsked(r, "예매");
        assertThat(r.has("reason")).isFalse();
        assertThat(confirmId(r)).isNotEqualTo(confirmId(asked));
        // 옛 번호는 이제 못 씀
        assertAsked(call(NEXT, answer(screen(sid, "3", "예매", "12월 5일"), asked, "YES")), "예매");
    }

    // ---------- 4. 「아니요」는 멈추고 세션은 이어짐 ----------

    @Test
    void noStopsAndSessionContinues() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        JsonNode r = call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, "NO"));
        assertThat(r.path("status").asText()).isEqualTo("STOP");
        assertThat(r.path("reason").asText()).isEqualTo("USER_DECLINED");
        assertThat(r.has("target")).isFalse();
        // [다시 해 볼게요]면 다시 물음
        ObjectNode retry = screen(sid, "2", "예매", "12월 5일");
        retry.put("requestId", "req_retry").put("stuck", "USER");
        assertAsked(call(NEXT, retry), "예매");
        // 다른 화면이면 평소처럼 짚음
        assertThat(call(NEXT, screen(sid, "4", "출발", "12월 5일")).path("status").asText()).isEqualTo("GUIDE");
    }

    /** 「아니요」 뒤 WAIT 재조회(대답 없이 같은 화면)는 같은 답. AI도 다시 안 부름(석주님 #41 12/27). */
    @Test
    void waitingAfterNoStaysDeclined() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, "NO"));
        AI.resetRequests();
        for (String id : new String[] {"req_w1", "req_w2"}) {
            JsonNode w = call(NEXT, waiting(sid, "12월 5일", id));
            assertThat(w.path("status").asText()).isEqualTo("STOP");
            assertThat(w.path("reason").asText()).isEqualTo("USER_DECLINED");
            assertThat(w.path("requestId").asText()).isEqualTo(id);
        }
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    /** 대답 뒤 유효 시간이 지났거나 화면이 바뀌었으면 재조회라도 대답을 버리고 새로 물음(C1 0.18.0). */
    @ParameterizedTest
    @ValueSource(strings = {"YES expired", "NO expired", "YES changed", "NO changed"})
    void waitingAfterStaleAnswerAsksAgain(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, what.split(" ")[0]));
        if (what.endsWith("expired")) {
            Thread.sleep(2100);
        }
        JsonNode r = call(NEXT, waiting(sid, what.endsWith("changed") ? "12월 6일" : "12월 5일", "req_w"));
        assertAsked(r, "예매");
        assertThat(confirmId(r)).isNotEqualTo(confirmId(asked));
    }

    /** 「네」 뒤 재조회라도 짚을 버튼이 그대로가 아니면 옛 버튼을 다시 짚지 않음(우진님 #55 12/28). */
    @ParameterizedTest
    @ValueSource(strings = {"disabled", "moved", "removed"})
    void waitingAfterYesChecksButtonAgain(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES"));
        ObjectNode w = waiting(sid, "12월 5일", "req_w");
        switch (what) {
            case "disabled" -> button(w).put("enabled", false);
            case "moved" -> button(w).put("idx", 42);
            default -> ((ArrayNode) w.path("screen").path("elements")).remove(3);
        }
        assertNotGuided(call(NEXT, w));
    }

    /** 「아니요」 뒤 재조회인데 그 버튼이 꺼지거나 번호가 바뀌거나 사라졌으면 옛 거절 말고 지금 화면을 봄. */
    @ParameterizedTest
    @ValueSource(strings = {"disabled", "moved", "removed"})
    void waitingAfterNoChecksButtonAgain(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        JsonNode no = call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, "NO"));
        assertThat(no.path("reason").asText()).isEqualTo("USER_DECLINED");
        // 그대로면 거절을 유지함
        assertThat(call(NEXT, waiting(sid, "12월 5일", "req_same")).path("reason").asText())
                .isEqualTo("USER_DECLINED");
        ObjectNode w = waiting(sid, "12월 5일", "req_w");
        switch (what) {
            case "disabled" -> button(w).put("enabled", false);
            case "moved" -> {
                button(w).put("idx", 42);
                stubPick(((ObjectNode) tap(0.95)).put("pick", 42));
            }
            default -> ((ArrayNode) w.path("screen").path("elements")).remove(3);
        }
        JsonNode r = call(NEXT, w);
        assertNotGuided(r);
        assertThat(r.path("reason").asText()).isNotEqualTo("USER_DECLINED");
        if ("moved".equals(what)) {
            assertAsked(r, "예매");
            assertThat(r.path("target").path("idx").asInt()).isEqualTo(42);
            assertThat(confirmId(r)).isNotEqualTo(confirmId(asked));
        } else {
            assertThat(r.path("status").asText()).as(r.toString()).isEqualTo("PICK_BY_USER");
        }
        // 버튼이 원래대로 돌아와도 버린 거절은 살아나지 않음
        stubPick(tap(0.95));
        assertAsked(call(NEXT, waiting(sid, "12월 5일", "req_back")), "예매");
    }

    /** 유효 시간은 처음 물은 때부터. 「네」가 시간을 늘리지 않음. */
    @Test
    void yesDoesNotExtendExpiry() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        Thread.sleep(1100);
        assertThat(call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES")).path("status").asText())
                .isEqualTo("GUIDE");
        Thread.sleep(1150);
        JsonNode r = call(NEXT, waiting(sid, "12월 5일", "req_w"));
        assertAsked(r, "예매");
        assertThat(confirmId(r)).isNotEqualTo(confirmId(asked));
    }

    /** 「네」 뒤 다른 요청(다음 확인의 거절 · 바뀐 화면 · 다른 버튼)이 있었으면 옛 화면 재조회로 「네」가 살아나지 않음. */
    @ParameterizedTest
    @ValueSource(strings = {"declined", "date", "other"})
    void olderYesDoesNotComeBack(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES"));
        JsonNode next = call(NEXT, screen(sid, "3", "other".equals(what) ? "출발" : "예매",
                "date".equals(what) ? "12월 6일" : "12월 5일"));
        if ("declined".equals(what)) {
            assertThat(call(NEXT, answer(screen(sid, "4", "예매", "12월 5일"), next, "NO")).path("reason").asText())
                    .isEqualTo("USER_DECLINED");
        }
        JsonNode r = call(NEXT, waiting(sid, "12월 5일", "req_w"));
        assertNotGuided(r);
        assertAsked(r, "예매");
        assertThat(confirmId(r)).isNotEqualTo(confirmId(asked));
    }

    /**
     * 재조회에서 한 번 못 쓰게 된 「네」는 버튼 · 화면이 원래대로 돌아와도 살아나지 않고 새로 물음(우진님 #55 12/28).
     * pay = 사이에 결제 화면을 봄, elsewhere = 사이에 다른 화면 번호로 재조회함.
     */
    @ParameterizedTest
    @ValueSource(strings = {"disabled", "removed", "moved", "date", "pay", "elsewhere"})
    void restoredButtonDoesNotReviveYes(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES"));
        ObjectNode w = waiting(sid, "date".equals(what) ? "12월 6일" : "12월 5일", "req_w1");
        switch (what) {
            case "disabled" -> button(w).put("enabled", false);
            case "moved" -> button(w).put("idx", 42);
            case "removed" -> ((ArrayNode) w.path("screen").path("elements")).remove(3);
            case "pay" -> w = withSession(read("/contracts/c1/ok16-next-pay-confirm.request.json"), sid);
            case "elsewhere" -> w.put("snapshotId", "snap_9");
            default -> { }
        }
        assertNotGuided(call(NEXT, w));
        JsonNode r = call(NEXT, waiting(sid, "12월 5일", "req_w2"));
        assertNotGuided(r);
        assertAsked(r, "예매");
        assertThat(confirmId(r)).isNotEqualTo(confirmId(asked));
        // 새로 물은 것에 「네」 하면 그때는 짚음
        assertThat(call(NEXT, answer(screen(sid, "3", "예매", "12월 5일"), r, "YES")).path("confirmedId").asText())
                .isEqualTo(confirmId(r));
    }

    /** 화면이 그대로인 재조회는 몇 번 와도, 같은 요청을 다시 보내도 같은 답(「네」를 다시 묻지 않음). */
    @Test
    void sameScreenWaitingAndResendKeepYes() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        ObjectNode yes = answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES");
        call(NEXT, yes);
        AI.resetRequests();
        for (ObjectNode again : new ObjectNode[] {waiting(sid, "12월 5일", "req_w1"), yes,
                waiting(sid, "12월 5일", "req_w1"), waiting(sid, "12월 5일", "req_w2")}) {
            JsonNode r = call(NEXT, again);
            assertThat(r.path("status").asText()).isEqualTo("GUIDE");
            assertThat(r.path("confirmedId").asText()).isEqualTo(confirmId(asked));
        }
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    /** 목록 끝(NO_MOVE)은 기억한 「네」보다 먼저 답하고, 그 뒤 재조회와 늦은 재전송에도 옛 「네」로 짚지 않음. */
    @ParameterizedTest
    @ValueSource(strings = {"waiting", "resend"})
    void listEndDropsYes(String after) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        ObjectNode yes = askedThenYes(sid);
        AI.resetRequests();
        ObjectNode end = waiting(sid, "12월 5일", "req_end");
        end.put("stuck", "NO_MOVE");
        JsonNode r = call(NEXT, end);
        assertNotGuided(r);
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
        assertNotGuided(call(NEXT, "resend".equals(after) ? yes : waiting(sid, "12월 5일", "req_w")));
    }

    /** 앞 목록에서 보낸 NO_MOVE가 새 화면의 질문이나 「네」 뒤에 늦게 와도, 새 확인 번호와 「네」는 그대로(우진님 #54 12/29). */
    @ParameterizedTest
    @CsvSource({"before yes, yes", "after yes, waiting", "after yes, resend"})
    void lateListEndKeepsNewYes(String when, String after) throws Exception {
        String sid = startGuiding();
        ObjectNode scroll = tap(0.95);
        scroll.put("action", "SCROLL").putNull("pick");
        scroll.putObject("scroll").put("dir", "NEXT");
        stubPick(scroll);
        ObjectNode list = screen(sid, "1", "출발", "12월 5일");
        assertThat(call(NEXT, list).path("scroll").path("dir").asText()).isEqualTo("NEXT");
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "2", "예매", "12월 5일"));
        assertAsked(asked, "예매");
        ObjectNode yes = answer(screen(sid, "3", "예매", "12월 5일"), asked, "YES");
        if ("after yes".equals(when)) {
            assertThat(call(NEXT, yes).path("status").asText()).isEqualTo("GUIDE");
        }
        AI.resetRequests();
        ObjectNode end = list.deepCopy();
        end.put("requestId", "req_end").put("stuck", "NO_MOVE");
        assertThat(call(NEXT, end).path("status").asText()).isEqualTo("PICK_BY_USER");
        ObjectNode next = yes;
        if ("waiting".equals(after)) {
            next = screen(sid, "3", "예매", "12월 5일");
            next.put("requestId", "req_w3").put("stuck", "WAITING");
        }
        JsonNode r = call(NEXT, next);
        assertThat(r.path("status").asText()).as(r.toString()).isEqualTo("GUIDE");
        assertThat(r.path("confirmedId").asText()).isEqualTo(confirmId(asked));
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    /** 「네」가 못 쓰게 된 뒤 처음 「네」 요청이 같은 번호로 다시 오면 강조도 AI 호출도 없이 WAIT, 재조회하면 새로 물음(우진님 #55 12/28). */
    @ParameterizedTest
    @ValueSource(strings = {"disabled", "removed", "moved", "pay", "other", "expired"})
    void lateResendOfDroppedYesDoesNotGuide(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        ObjectNode yes = answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES");
        call(NEXT, yes);
        ObjectNode w = waiting(sid, "12월 5일", "req_w1");
        switch (what) {
            case "disabled" -> button(w).put("enabled", false);
            case "moved" -> button(w).put("idx", 42);
            case "removed" -> ((ArrayNode) w.path("screen").path("elements")).remove(3);
            case "pay" -> w = withSession(read("/contracts/c1/ok16-next-pay-confirm.request.json"), sid);
            case "other" -> w = screen(sid, "3", "출발", "12월 5일");
            default -> Thread.sleep(2100);
        }
        if (!"expired".equals(what)) {
            call(NEXT, w);
        }
        AI.resetRequests();
        assertHeldBack(call(NEXT, yes));
        assertHeldBack(call(NEXT, yes));
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
        JsonNode r = call(NEXT, waiting(sid, "12월 5일", "req_w2"));
        assertAsked(r, "예매");
        assertThat(confirmId(r)).isNotEqualTo(confirmId(asked));
    }

    /** 새로 물은 뒤 옛 「네」 요청이 늦게 와도 새 확인 번호는 그대로 살아 있음. unused = 옛 「네」가 짚지 못하고 끝난 경우. */
    @ParameterizedTest
    @ValueSource(strings = {"same screen", "next screen", "unused", "many between"})
    void lateResendKeepsNewConfirm(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        ObjectNode yes = answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES");
        if ("unused".equals(what)) {
            button(yes).put("enabled", false);
        }
        call(NEXT, yes);
        if ("same screen".equals(what)) {
            ObjectNode off = waiting(sid, "12월 5일", "req_w1");
            button(off).put("enabled", false);
            call(NEXT, off);
        }
        for (int i = 0; "many between".equals(what) && i < 10; i++) {
            assertAsked(call(NEXT, screen(sid, "m" + i, "예매", "12월 5일")), "예매");
        }
        JsonNode fresh = call(NEXT, "same screen".equals(what) ? waiting(sid, "12월 5일", "req_w2")
                : screen(sid, "3", "예매", "12월 5일"));
        assertAsked(fresh, "예매");
        AI.resetRequests();
        assertHeldBack(call(NEXT, yes));
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
        JsonNode r = call(NEXT, answer(screen(sid, "4", "예매", "12월 5일"), fresh, "YES"));
        assertThat(r.path("confirmedId").asText()).as(r.toString()).isEqualTo(confirmId(fresh));
        // 새 「네」로 짚은 뒤에도 옛 요청은 강조하지 않고, 새 강조는 그대로
        assertHeldBack(call(NEXT, yes));
        ObjectNode w = screen(sid, "4", "예매", "12월 5일");
        w.put("requestId", "req_w4").put("stuck", "WAITING");
        assertThat(call(NEXT, w).path("confirmedId").asText()).isEqualTo(confirmId(fresh));
    }

    /** 옛 질문 요청이 늦게 다시 와도 같은 질문을 돌려줄 뿐, 새 확인 번호는 그대로. */
    @Test
    void lateResendOfOldQuestionKeepsNewConfirm() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        ObjectNode first = screen(sid, "1", "예매", "12월 5일");
        JsonNode asked = call(NEXT, first);
        Thread.sleep(2100);
        JsonNode fresh = call(NEXT, screen(sid, "2", "예매", "12월 5일"));
        AI.resetRequests();
        assertThat(confirmId(call(NEXT, first))).isEqualTo(confirmId(asked));
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
        assertThat(call(NEXT, answer(screen(sid, "3", "예매", "12월 5일"), fresh, "YES")).path("confirmedId").asText())
                .isEqualTo(confirmId(fresh));
    }

    // ---------- 옛 화면의 늦은 요청은 새 질문 · 새 「네」를 못 바꿈(우진님 #55 12/28 2차) ----------

    /** 새로 물은 뒤 옛 화면 재조회가 와도 새 확인 번호와 새 「네」의 답은 그대로. */
    @ParameterizedTest
    @ValueSource(strings = {"before yes", "after yes"})
    void lateWaitingKeepsNewConfirm(String when) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        ObjectNode yes = askedThenYes(sid);
        JsonNode fresh = call(NEXT, screen(sid, "3", "예매", "12월 5일"));
        assertHeldBack(call(NEXT, yes));
        ObjectNode freshYes = answer(screen(sid, "4", "예매", "12월 5일"), fresh, "YES");
        if ("after yes".equals(when)) {
            call(NEXT, freshYes);
        }
        AI.resetRequests();
        // 옛 화면은 새로 판단하되(AI 한 번), 다른 번호로 또 물어도 같은 질문
        JsonNode old = call(NEXT, waiting(sid, "12월 5일", "req_w1"));
        assertAsked(old, "예매");
        assertThat(confirmId(call(NEXT, waiting(sid, "12월 5일", "req_w1")))).isEqualTo(confirmId(old));
        assertThat(confirmId(call(NEXT, waiting(sid, "12월 5일", "req_w2")))).isEqualTo(confirmId(old));
        AI.verify(1, postRequestedFor(urlEqualTo("/ai/v1/pick")));
        assertThat(call(NEXT, freshYes).path("confirmedId").asText()).isEqualTo(confirmId(fresh));
        assertThat(call(NEXT, waitingOn4(sid)).path("confirmedId").asText()).isEqualTo(confirmId(fresh));
        AI.verify(1, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    /** 「네」 직후의 재조회가 새 질문 뒤 같은 번호로 다시 와도 AI 없이 WAIT, 새 확인 번호는 그대로. */
    @Test
    void resentWaitingKeepsNewConfirm() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        askedThenYes(sid);
        ObjectNode w = waiting(sid, "12월 5일", "req_w1");
        assertThat(call(NEXT, w).path("status").asText()).isEqualTo("GUIDE");
        JsonNode fresh = call(NEXT, screen(sid, "3", "예매", "12월 5일"));
        AI.resetRequests();
        assertHeldBack(call(NEXT, w));
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
        assertThat(call(NEXT, answer(screen(sid, "4", "예매", "12월 5일"), fresh, "YES")).path("confirmedId").asText())
                .isEqualTo(confirmId(fresh));
    }

    /** 같은 재조회 요청이 두 번 오면 같은 답이고 AI는 한 번만. 버튼이 다시 켜진 새 재조회는 새로 물음. */
    @Test
    void resentWaitingCallsAiOnce() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        ObjectNode yes = askedThenYes(sid);
        ObjectNode off = waiting(sid, "12월 5일", "req_w1");
        button(off).put("enabled", false);
        AI.resetRequests();
        JsonNode r = call(NEXT, off);
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertHeldBack(call(NEXT, yes));
        assertThat(call(NEXT, off)).isEqualTo(r);
        AI.verify(1, postRequestedFor(urlEqualTo("/ai/v1/pick")));
        assertAsked(call(NEXT, waiting(sid, "12월 5일", "req_w2")), "예매");
    }

    /** 확인과 상관없는 옛 화면 · 결제 화면의 요청이 늦게 다시 와도 새 질문과 새 「네」는 그대로. */
    @ParameterizedTest
    @ValueSource(strings = {"plain", "pay"})
    void lateResendOfOtherScreenKeepsNewConfirm(String what) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        ObjectNode first = "pay".equals(what)
                ? withSession(read("/contracts/c1/ok16-next-pay-confirm.request.json"), sid)
                : screen(sid, "2", "출발", "12월 5일");
        JsonNode r = call(NEXT, first);
        JsonNode fresh = call(NEXT, screen(sid, "3", "예매", "12월 5일"));
        AI.resetRequests();
        assertThat(call(NEXT, first).path("status").asText()).isEqualTo(r.path("status").asText());
        assertThat(call(NEXT, answer(screen(sid, "4", "예매", "12월 5일"), fresh, "YES")).path("confirmedId").asText())
                .isEqualTo(confirmId(fresh));
        call(NEXT, first);
        assertThat(call(NEXT, waitingOn4(sid)).path("confirmedId").asText()).isEqualTo(confirmId(fresh));
        AI.verify(0, postRequestedFor(urlEqualTo("/ai/v1/pick")));
    }

    /** 옛 화면의 AI 답이 새 질문보다 늦게 와도 새 확인 번호는 그대로. */
    @Test
    void slowOldScreenKeepsNewConfirm() throws Exception {
        String sid = startGuiding();
        stubSlowPick();
        assertThat(call(NEXT, screen(sid, "2", "예매", "12월 5일")).path("status").asText()).isEqualTo("WAIT");
        stubPick(tap(0.95));
        JsonNode fresh = call(NEXT, screen(sid, "3", "예매", "12월 6일"));
        assertAsked(fresh, "예매");
        assertAsked(call(NEXT, waiting(sid, "12월 5일", "req_w1")), "예매");
        assertThat(call(NEXT, answer(screen(sid, "4", "예매", "12월 6일"), fresh, "YES")).path("confirmedId").asText())
                .isEqualTo(confirmId(fresh));
    }

    /** WAIT을 받았던 요청이 질문이 나간 뒤 다시 와도 같은 질문. AI도 다시 안 부름. */
    @Test
    void resendOfWaitedRequestGetsSameQuestion() throws Exception {
        String sid = startGuiding();
        stubSlowPick();
        ObjectNode first = screen(sid, "2", "예매", "12월 5일");
        assertThat(call(NEXT, first).path("status").asText()).isEqualTo("WAIT");
        JsonNode asked = call(NEXT, waiting(sid, "12월 5일", "req_w1"));
        assertAsked(asked, "예매");
        assertThat(confirmId(call(NEXT, first))).isEqualTo(confirmId(asked));
        AI.verify(1, postRequestedFor(urlEqualTo("/ai/v1/pick")));
        assertThat(call(NEXT, answer(screen(sid, "3", "예매", "12월 5일"), asked, "YES")).path("status").asText())
                .isEqualTo("GUIDE");
    }

    /** sessionId는 새 세션을 연 답에만. 그 세션 번호로 다시 물은 답에는 없음(C1 NextResponse.sessionId). */
    @Test
    void replayDoesNotRepeatSessionId() throws Exception {
        stubPick(tap(0.95));
        ObjectNode first = screen("sess_gone", "2", "예매", "12월 5일");
        first.putObject("goal").put("task", "book_ticket").putObject("slots").put("arrival", "부산");
        JsonNode asked = call(NEXT, first);
        assertAsked(asked, "예매");
        String sid = asked.path("sessionId").asText();
        assertThat(sid).isNotBlank();
        JsonNode again = call(NEXT, waiting(sid, "12월 5일", "req_w1"));
        assertThat(confirmId(again)).isEqualTo(confirmId(asked));
        assertThat(again.has("sessionId")).isFalse();
    }

    /** snap_1에서 묻고 snap_2에서 「네」로 짚음. 그 「네」 요청을 돌려줌. */
    private ObjectNode askedThenYes(String sid) throws Exception {
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        ObjectNode yes = answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES");
        assertThat(call(NEXT, yes).path("status").asText()).isEqualTo("GUIDE");
        return yes;
    }

    private ObjectNode waitingOn4(String sid) throws Exception {
        ObjectNode w = screen(sid, "4", "예매", "12월 5일");
        w.put("requestId", "req_w4").put("stuck", "WAITING");
        return w;
    }

    private void stubSlowPick() throws IOException {
        AI.stubFor(post(urlEqualTo("/ai/v1/pick")).willReturn(aResponse().withStatus(200).withFixedDelay(1500)
                .withHeader("Content-Type", "application/json").withBody(mapper.writeValueAsBytes(tap(0.95)))));
    }

    /** 옛 「네」를 버리고 주는 답: 강조 없이 기다렸다 다시 묻게 함. */
    private static void assertHeldBack(JsonNode r) {
        assertNotGuided(r);
        assertThat(r.path("status").asText()).as(r.toString()).isEqualTo("WAIT");
        assertThat(r.path("reason").asText()).isEqualTo("CONFIRM_CHANGED");
        assertThat(r.path("retryAfterMs").asLong()).isPositive();
        assertThat(r.has("target")).isFalse();
        assertThat(r.has("tapPolicy")).isFalse();
    }

    private static void assertNotGuided(JsonNode r) {
        assertThat(r.path("status").asText()).as(r.toString()).isNotEqualTo("GUIDE");
        assertThat(r.has("confirmedId")).isFalse();
    }

    private ObjectNode waiting(String sid, String date, String requestId) throws Exception {
        ObjectNode w = screen(sid, "2", "예매", date);
        w.put("requestId", requestId).put("stuck", "WAITING");
        return w;
    }

    // ---------- 그 밖의 안전 ----------

    /** 카드를 띄울 버튼이 아니면 지금처럼 직접 누르기. */
    @ParameterizedTest
    @ValueSource(strings = {"할인 받고 주문하기 결제", "결제하기", "송금", "장바구니 삭제"})
    void otherMoneyButtonsStayHeld(String label) throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode r = call(NEXT, screen(sid, "1", label, "12월 5일"));
        assertThat(r.path("status").asText()).isEqualTo("PICK_BY_USER");
        assertThat(r.has("confirm")).isFalse();
    }

    @Test
    void lowConfidenceDoesNotAsk() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.86));
        assertThat(call(NEXT, screen(sid, "1", "예매", "12월 5일")).path("status").asText()).isEqualTo("PICK_BY_USER");
    }

    /** 「네」가 와도 동의를 껐으면 멈춤이 먼저. */
    @Test
    void withdrawnConsentBeatsYes() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        jdbc.update("UPDATE account.consent SET withdrawn_at = now() WHERE account_id = ?", account);
        JsonNode r = call(NEXT, answer(screen(sid, "2", "예매", "12월 5일"), asked, "YES"));
        assertThat(r.path("reason").asText()).isEqualTo("NO_AI_CONSENT");
    }

    /** 「네」 사이에 결제 화면으로 넘어갔으면 민감 화면 멈춤이 먼저. */
    @Test
    void sensitiveScreenBeatsYes() throws Exception {
        String sid = startGuiding();
        stubPick(tap(0.95));
        JsonNode asked = call(NEXT, screen(sid, "1", "예매", "12월 5일"));
        ObjectNode pay = withSession(read("/contracts/c1/ok16-next-pay-confirm.request.json"), sid);
        assertThat(call(NEXT, answer(pay, asked, "YES")).path("reason").asText()).isEqualTo("SENSITIVE_SCREEN");
    }

    @Test
    void wrongAnswerValueIsRejected() throws Exception {
        String sid = startGuiding();
        ObjectNode req = screen(sid, "1", "예매", "12월 5일");
        req.putObject("confirmation").put("confirmId", "cf_1").put("answer", "MAYBE");
        MvcResult res = mvc.perform(MockMvcRequestBuilders.post(NEXT)
                .header("Authorization", "Bearer " + TestTokens.token(account))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(req))).andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(400);
    }

    // ---------- 도움 ----------

    private static final String NEXT = "/v1/guide/next";

    /** 묻는 답이면 앱이 짚지 않게 status가 CONFIRM이고, 짚기용 값은 없음. */
    private static void assertAsked(JsonNode r, String label) {
        assertThat(r.path("status").asText()).as(r.toString()).isEqualTo("CONFIRM");
        assertThat(r.path("target").path("text").asText()).isEqualTo(label);
        assertThat(confirmId(r)).startsWith("cf_").hasSizeLessThanOrEqualTo(64);
        assertThat(r.path("confirm").path("say").asText()).endsWith("누를까요?").hasSizeLessThanOrEqualTo(200);
        assertThat(r.has("tapPolicy")).isFalse();
        assertThat(r.has("confirmedId")).isFalse();
    }

    private static String confirmId(JsonNode r) {
        return r.path("confirm").path("confirmId").asText();
    }

    /** ok04 화면의 3번 버튼 글자를 바꾸고, 0번 글자 칸에 내용(날짜 · 금액)을 넣음. */
    private ObjectNode screen(String sid, String n, String label, String fact) throws IOException {
        ObjectNode req = withSession(read("/contracts/c1/ok04-next-ai.request.json"), sid);
        req.put("requestId", "req_" + n).put("snapshotId", "snap_" + n);
        button(req).put("text", label);
        ((ObjectNode) req.path("screen").path("elements").get(0)).put("text", fact);
        return req;
    }

    private static ObjectNode button(JsonNode req) {
        return (ObjectNode) req.path("screen").path("elements").get(3);
    }

    private static ObjectNode answer(ObjectNode req, JsonNode asked, String yesNo) {
        req.putObject("confirmation").put("confirmId", confirmId(asked)).put("answer", yesNo);
        return req;
    }

    private String startGuiding() throws Exception {
        stubAi("/ai/v1/intent", read("/contracts/c2/ok01-intent-new.response.json"));
        String sid = call("/v1/guide/intent", read("/contracts/c1/ok02-intent-voice.request.json"))
                .path("sessionId").asText();
        call("/v1/guide/intent", withSession(read("/contracts/c1/ok03-intent-yes.request.json"), sid));
        return sid;
    }

    private ObjectNode tap(double confidence) throws IOException {
        ObjectNode t = (ObjectNode) read("/contracts/c2/ok02-pick-tap.response.json");
        t.put("confidence", confidence);
        return t;
    }

    private void stubPick(JsonNode body) throws IOException {
        stubAi("/ai/v1/pick", body);
    }

    private void stubAi(String path, JsonNode body) throws IOException {
        AI.stubFor(post(urlEqualTo(path)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody(mapper.writeValueAsBytes(body))));
    }

    private JsonNode call(String path, JsonNode body) throws Exception {
        MvcResult res = mvc.perform(MockMvcRequestBuilders.post(path)
                        .header("Authorization", "Bearer " + TestTokens.token(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andReturn();
        assertThat(res.getResponse().getStatus()).as(res.getResponse().getContentAsString()).isEqualTo(200);
        return mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ObjectNode withSession(JsonNode node, String sid) {
        ObjectNode copy = node.deepCopy();
        copy.put("sessionId", sid);
        return copy;
    }

    private JsonNode read(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return mapper.readTree(in);
        }
    }
}
