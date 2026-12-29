package com.dotori.guide.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 파드 메모리에 두는 작업 표. 작업은 가상 스레드 하나에서 돈다(요청 스레드는 8초까지만 기다림).
 * 파드가 여러 개면 같은 발언의 다시 묻기가 다른 파드로 갈 수 있다 → 그때는 작업이 없어 포기 응답(12/18 범위 밖, 확인 필요).
 */
@Component
class MemoryInFlightJobs implements InFlightJobs {

    private static final Logger log = LoggerFactory.getLogger(MemoryInFlightJobs.class);
    private static final Duration KEEP_AFTER_DEADLINE = Duration.ofSeconds(60);
    /** 읽기 제한 시계와 벽시계가 어긋나는 몇 ms를 봐주는 폭. 이 안에서 읽기가 끊기면 마감으로 본다. */
    private static final long CLOCK_SLACK_MS = 50;

    private record Job(String sessionId, Instant startedAt, CompletableFuture<JsonNode> result, Future<?> task) {
    }

    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Clock clock;
    private final Duration waitBudget;
    private final Duration deadline;

    MemoryInFlightJobs(Clock clock,
                       @Value("${dotori.ai.wait-budget}") Duration waitBudget,
                       @Value("${dotori.ai.job-deadline}") Duration deadline) {
        this.clock = clock;
        this.waitBudget = waitBudget;
        this.deadline = deadline;
    }

    @Override
    public String start(String key, String sessionId, Function<AiHeaders, JsonNode> work, String traceId) {
        purgeOld();
        jobs.computeIfAbsent(key, k -> {
            Instant started = clock.instant();
            CompletableFuture<JsonNode> result = new CompletableFuture<>();
            Future<?> task = executor.submit(() -> run(k, started, work, traceId, result));
            return new Job(sessionId, started, result, task);
        });
        return key;
    }

    private void run(String key, Instant started, Function<AiHeaders, JsonNode> work, String traceId,
                     CompletableFuture<JsonNode> result) {
        int attempt = 1;
        while (true) {
            long remaining = remainingMs(started);
            if (remaining <= 0) {
                result.completeExceptionally(new AiCallException("JOB_DEADLINE", false, "deadline"));
                return;
            }
            try {
                JsonNode value = work.apply(new AiHeaders(traceId, key, attempt, remaining));
                // 답이 도착한 시각으로 마감을 본다(C2 0.6.0 작업 15초). 마감 전에 온 답은 늦게 다시 물어도 돌려주고,
                // 마감 뒤에 온 답은 버린다(우진님 #24 리뷰 12/17: 16초 도착 답이 17초 재조회에 성공으로 나가던 문제)
                if (!clock.instant().isBefore(started.plus(deadline))) {
                    log.info("ai answer after deadline job={}", C2CallLog.hashJobId(key));
                    result.completeExceptionally(new AiCallException("JOB_DEADLINE", false, "deadline"));
                } else {
                    result.complete(value);
                }
                return;
            } catch (AiCallException e) {
                // 읽기 제한과 작업 마감이 같은 값이라, 마감까지 답을 못 읽은 것은 연결 문제가 아니라 마감으로 남김
                // (우진님 12/23 실기기 시험: 늦은 AI가 give up code=CONNECTION으로 남아 원인을 못 가름)
                if (e.readStopped() && remainingMs(started) <= CLOCK_SLACK_MS) {
                    log.info("ai read stopped at deadline job={}", C2CallLog.hashJobId(key));
                    result.completeExceptionally(new AiCallException("JOB_DEADLINE", false, "deadline"));
                    return;
                }
                // 모델 호출 다시 하기는 작업 전체에서 최대 1번(C2 「다시 하기」), 남은 시간이 있을 때만
                if (e.retryable() && attempt == 1 && remainingMs(started) > 1000) {
                    // job 번호엔 세션 · 화면 번호가 들어 있어 c2_call_log와 같은 가린 값으로 남김(우진님 #37 리뷰 12/22)
                    log.info("ai retry job={} code={}", C2CallLog.hashJobId(key), e.code());
                    attempt++;
                    continue;
                }
                result.completeExceptionally(e);
                return;
            } catch (RuntimeException e) {
                result.completeExceptionally(new AiCallException("CLIENT_ERROR", false, e.getClass().getSimpleName()));
                return;
            }
        }
    }

    @Override
    public boolean exists(String key) {
        return jobs.containsKey(key);
    }

    @Override
    public Outcome await(String key) {
        Job job = jobs.get(key);
        if (job == null) {
            return new Outcome(null, new AiCallException("JOB_NOT_FOUND", false, "no job"));
        }
        long remaining = remainingMs(job.startedAt());
        long wait = Math.max(0, Math.min(waitBudget.toMillis(), remaining));
        // 남은 시간을 다 기다렸으면 그것으로 마감. 벽시계를 다시 보면 몇 ms 어긋날 때 WAIT가 한 번 더 나가
        // 직접 고르기가 15초 대신 18초에 왔음(5.1.2.2 지연 시험)
        boolean untilDeadline = remaining <= waitBudget.toMillis();
        try {
            JsonNode value = job.result().get(wait, TimeUnit.MILLISECONDS);
            jobs.remove(key);
            return new Outcome(value, null);
        } catch (TimeoutException e) {
            if (untilDeadline || remainingMs(job.startedAt()) <= 0) {
                close(key, job);
                return new Outcome(null, new AiCallException("JOB_DEADLINE", false, "deadline"));
            }
            return new Outcome(null, null);
        } catch (ExecutionException e) {
            jobs.remove(key);
            Throwable cause = e.getCause();
            return new Outcome(null, cause instanceof AiCallException a ? a
                    : new AiCallException("CLIENT_ERROR", false, String.valueOf(cause)));
        } catch (CancellationException e) {
            jobs.remove(key);
            return new Outcome(null, new AiCallException("CANCELLED", false, "cancelled"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(null, new AiCallException("INTERRUPTED", false, "interrupted"));
        }
    }

    @Override
    public void cancelSession(String sessionId) {
        jobs.forEach((key, job) -> {
            if (job.sessionId().equals(sessionId)) {
                close(key, job);
            }
        });
    }

    @Override
    public Optional<Long> elapsedMs(String key) {
        Job job = jobs.get(key);
        return job == null ? Optional.empty()
                : Optional.of(Duration.between(job.startedAt(), clock.instant()).toMillis());
    }

    private void close(String key, Job job) {
        jobs.remove(key);
        job.result().cancel(true);
        job.task().cancel(true);
    }

    private long remainingMs(Instant started) {
        return deadline.toMillis() - Duration.between(started, clock.instant()).toMillis();
    }

    private void purgeOld() {
        Instant limit = clock.instant().minus(deadline).minus(KEEP_AFTER_DEADLINE);
        jobs.forEach((key, job) -> {
            if (job.startedAt().isBefore(limit)) {
                close(key, job);
            }
        });
    }
}
