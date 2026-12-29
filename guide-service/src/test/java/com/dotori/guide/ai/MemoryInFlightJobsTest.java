package com.dotori.guide.ai;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * 작업 15초 마감은 AI 답이 「도착한 시각」으로 판정한다(우진님 #24 리뷰 12/17).
 * 8초에 WAIT를 받고 17초에 다시 물었을 때: 14초에 온 답은 돌려주고, 16초에 온 답은 버린다.
 */
class MemoryInFlightJobsTest {

    private static final Instant T0 = Instant.parse("2026-12-18T00:00:00Z");

    /** 시험에서 손으로 옮기는 시계. */
    private static final class MovableClock extends Clock {
        private volatile Instant now = T0;

        void set(Duration sinceStart) { now = T0.plus(sinceStart); }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final MovableClock clock = new MovableClock();
    private final MemoryInFlightJobs jobs =
            new MemoryInFlightJobs(clock, Duration.ofSeconds(8), Duration.ofSeconds(15));

    @Test
    void answerBeforeDeadlineIsReturnedEvenIfAskedLate() throws Exception {
        InFlightJobs.Outcome out = askAgainAt17s(Duration.ofSeconds(14));

        assertThat(out.error()).isNull();
        assertThat(out.result().path("ok").asBoolean()).isTrue();
    }

    @Test
    void answerAfterDeadlineIsDropped() throws Exception {
        InFlightJobs.Outcome out = askAgainAt17s(Duration.ofSeconds(16));

        assertThat(out.result()).isNull();
        assertThat(out.error()).isNotNull();
        assertThat(out.error().code()).isEqualTo("JOB_DEADLINE");
    }

    @Test
    void readStoppedBeforeDeadlineKeepsItsCode() throws Exception {
        assertThat(codeWhenFailsAt(Duration.ofMillis(14_500), true)).isEqualTo("CONNECTION");
    }

    @Test
    void readStoppedAtDeadlineIsDeadline() throws Exception {
        assertThat(codeWhenFailsAt(Duration.ofSeconds(15), true)).isEqualTo("JOB_DEADLINE");
    }

    @Test
    void readStoppedFewMsBeforeDeadlineIsDeadline() throws Exception {
        assertThat(codeWhenFailsAt(Duration.ofMillis(14_995), true)).isEqualTo("JOB_DEADLINE");
    }

    @Test
    void connectFailureAfterDeadlineKeepsItsCode() throws Exception {
        assertThat(codeWhenFailsAt(Duration.ofSeconds(16), false)).isEqualTo("CONNECTION");
    }

    /**
     * 마감까지 기다렸는데 벽시계가 조금 늦게 가도 「잠시만요」를 한 번 더 주지 않는다(5.1.2.2).
     * 시계를 멈춰 두고 실제로만 0.3초 기다리게 해 두 시계가 어긋난 때를 만든다.
     */
    @Test
    void waitingUntilDeadlineIsDeadlineEvenIfClockLags() {
        MemoryInFlightJobs shortJobs = new MemoryInFlightJobs(clock, Duration.ofSeconds(8), Duration.ofMillis(300));
        CountDownLatch never = new CountDownLatch(1);
        shortJobs.start("job-lag", "gs_1", headers -> {
            try {
                never.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return JsonNodeFactory.instance.objectNode();
        }, "trace-1");

        InFlightJobs.Outcome out = shortJobs.await("job-lag");

        assertThat(out.pending()).isFalse();
        assertThat(out.error().code()).isEqualTo("JOB_DEADLINE");
    }

    private String codeWhenFailsAt(Duration at, boolean readStopped) throws Exception {
        jobs.start("job-f", "gs_1", headers -> {
            clock.set(at);
            throw new AiCallException("CONNECTION", true, "stopped", readStopped);
        }, "trace-1");
        Thread.sleep(200);
        return jobs.await("job-f").error().code();
    }

    @Test
    void retryAndLateLogsHideJobId() throws Exception {
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger logger = (Logger) LoggerFactory.getLogger(MemoryInFlightJobs.class);
        logger.addAppender(logs);
        try {
            String raw = "pick:gs_419c0dc7ad162d45:snap_0001";
            AtomicInteger calls = new AtomicInteger();
            jobs.start(raw, "gs_419c0dc7ad162d45", headers -> {
                if (calls.incrementAndGet() == 1) {
                    throw new AiCallException("AI_BUSY", true, "busy for " + headers.jobId());
                }
                clock.set(Duration.ofSeconds(16));
                return JsonNodeFactory.instance.objectNode().put("ok", true);
            }, "trace-1");
            InFlightJobs.Outcome out = jobs.await(raw);
            assertThat(out.error()).isNotNull();

            List<String> lines = logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertThat(lines).anyMatch(l -> l.startsWith("ai retry job="))
                    .anyMatch(l -> l.startsWith("ai answer after deadline job="));
            assertThat(String.join("\n", lines)).doesNotContain("gs_", "snap_", "pick:")
                    .contains(C2CallLog.hashJobId(raw));
        } finally {
            logger.detachAppender(logs);
        }
    }

    /** AI 답이 arrival에 도착하고, 폰은 17초에 다시 묻는다. */
    private InFlightJobs.Outcome askAgainAt17s(Duration arrival) throws Exception {
        CountDownLatch answered = new CountDownLatch(1);
        jobs.start("job-1", "gs_1", headers -> {
            clock.set(arrival);
            answered.countDown();
            JsonNode value = JsonNodeFactory.instance.objectNode().put("ok", true);
            return value;
        }, "trace-1");

        assertThat(answered.await(5, TimeUnit.SECONDS)).isTrue();
        // 작업 스레드가 결과를 적을 때까지 잠깐 둠(답 도착 뒤 결과 적기까지는 같은 스레드의 다음 줄)
        Thread.sleep(200);
        clock.set(Duration.ofSeconds(17));
        return jobs.await("job-1");
    }
}
