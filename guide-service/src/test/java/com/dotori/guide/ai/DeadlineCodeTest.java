package com.dotori.guide.ai;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * AI 답을 읽는 제한과 작업 마감이 같은 값(15초)이라, 늦은 AI가 「연결 실패」로 기록되던 문제(우진님 12/23 실기기 시험).
 * 진짜 HTTP로 확인한다. 시험에서는 둘 다 1초로 줄인다.
 */
class DeadlineCodeTest {

    private static final Duration DEADLINE = Duration.ofSeconds(1);

    private JsonNode lastCall;

    @Test
    void noAnswerUntilDeadlineIsDeadline() throws Exception {
        assertThat(codeWhenServerStalls(0)).isEqualTo("JOB_DEADLINE");
        assertCall("CONNECTION", null);
    }

    @Test
    void answerStoppedHalfwayUntilDeadlineIsDeadline() throws Exception {
        assertThat(codeWhenServerStalls(200)).isEqualTo("JOB_DEADLINE");
        assertCall("CLIENT_ERROR", 200);
    }

    @Test
    void errorBodyStoppedHalfwayUntilDeadlineIsDeadline() throws Exception {
        // 503 머리말과 본문 앞부분만 오고 멈춤: 끝까지 받은 503과 갈라야 함(우진님 #42 12/23)
        assertThat(codeWhenServerStalls(503)).isEqualTo("JOB_DEADLINE");
        assertCall("CLIENT_ERROR", 503);
    }

    @Test
    void fullErrorBodyStaysHttpStatus() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            byte[] body = "{\"detail\":\"busy\"}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(503, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        try {
            assertThat(codeAfterDeadline(server.getAddress().getPort())).isEqualTo("HTTP_503");
            assertCall("HTTP_503", 503);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void refusedConnectionStaysConnection() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = s.getLocalPort();
        }
        assertThat(codeAfterDeadline(closedPort)).isEqualTo("CONNECTION");
    }

    /** 답을 안 주는 AI. status가 0이 아니면 그 상태의 머리말과 본문 앞부분만 보내고 멈춘다. */
    private String codeWhenServerStalls(int status) throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(pool);
            server.createContext("/", ex -> {
                try {
                    if (status != 0) {
                        ex.getResponseHeaders().add("Content-Type", "application/json");
                        ex.sendResponseHeaders(status, 1000);
                        ex.getResponseBody().write("{\"action\":".getBytes(StandardCharsets.UTF_8));
                        ex.getResponseBody().flush();
                    }
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    ex.close();
                }
            });
            server.start();
            try {
                return codeAfterDeadline(server.getAddress().getPort());
            } finally {
                release.countDown();
                server.stop(0);
            }
        }
    }

    /** 마지막 호출 한 건의 기록(c2_call_log). 작업의 마감 코드와 따로 남는다. */
    private void assertCall(String errorCode, Integer httpStatus) {
        assertThat(lastCall.path("error_code").asText()).isEqualTo(errorCode);
        if (httpStatus == null) {
            assertThat(lastCall.path("http_status").isNull()).isTrue();
        } else {
            assertThat(lastCall.path("http_status").asInt()).isEqualTo(httpStatus);
        }
    }

    /** 작업이 스스로 끝난 뒤에 물어, 기다리던 쪽이 아니라 작업이 남긴 코드를 본다. */
    private String codeAfterDeadline(int port) throws Exception {
        String url = "http://127.0.0.1:" + port;
        HttpAiClient client = new HttpAiClient(url, url, DEADLINE, true, new ObjectMapper());
        MemoryInFlightJobs jobs = new MemoryInFlightJobs(Clock.systemUTC(), DEADLINE, DEADLINE);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger logger = (Logger) LoggerFactory.getLogger("c2_call_log");
        logger.addAppender(logs);
        try {
            jobs.start("job-1", "gs_1", h -> client.pick(Map.of("step", "other"), h), "trace-1");
            Thread.sleep(DEADLINE.toMillis() + 700);
        } finally {
            logger.detachAppender(logs);
        }
        lastCall = new ObjectMapper().readTree(logs.list.get(logs.list.size() - 1).getFormattedMessage());
        InFlightJobs.Outcome out = jobs.await("job-1");
        assertThat(out.error()).isNotNull();
        return out.error().code();
    }
}
