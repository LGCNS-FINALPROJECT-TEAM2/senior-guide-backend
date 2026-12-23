package com.dotori.guide.ai;

import static org.assertj.core.api.Assertions.assertThat;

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

/**
 * AI 답을 읽는 제한과 작업 마감이 같은 값(15초)이라, 늦은 AI가 「연결 실패」로 기록되던 문제(우진님 12/23 실기기 시험).
 * 진짜 HTTP로 확인한다. 시험에서는 둘 다 1초로 줄인다.
 */
class DeadlineCodeTest {

    private static final Duration DEADLINE = Duration.ofSeconds(1);

    @Test
    void noAnswerUntilDeadlineIsDeadline() throws Exception {
        assertThat(codeWhenServerStalls(false)).isEqualTo("JOB_DEADLINE");
    }

    @Test
    void answerStoppedHalfwayUntilDeadlineIsDeadline() throws Exception {
        assertThat(codeWhenServerStalls(true)).isEqualTo("JOB_DEADLINE");
    }

    @Test
    void refusedConnectionStaysConnection() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = s.getLocalPort();
        }
        assertThat(codeAfterDeadline(closedPort)).isEqualTo("CONNECTION");
    }

    /** 답을 안 주는 AI. headersFirst면 머리말과 본문 앞부분만 보내고 멈춘다. */
    private String codeWhenServerStalls(boolean headersFirst) throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(pool);
            server.createContext("/", ex -> {
                try {
                    if (headersFirst) {
                        ex.getResponseHeaders().add("Content-Type", "application/json");
                        ex.sendResponseHeaders(200, 1000);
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

    /** 작업이 스스로 끝난 뒤에 물어, 기다리던 쪽이 아니라 작업이 남긴 코드를 본다. */
    private String codeAfterDeadline(int port) throws Exception {
        String url = "http://127.0.0.1:" + port;
        HttpAiClient client = new HttpAiClient(url, url, DEADLINE, false, new ObjectMapper());
        MemoryInFlightJobs jobs = new MemoryInFlightJobs(Clock.systemUTC(), DEADLINE, DEADLINE);
        jobs.start("job-1", "gs_1", h -> client.pick(Map.of("step", "other"), h), "trace-1");
        Thread.sleep(DEADLINE.toMillis() + 700);
        InFlightJobs.Outcome out = jobs.await("job-1");
        assertThat(out.error()).isNotNull();
        return out.error().code();
    }
}
