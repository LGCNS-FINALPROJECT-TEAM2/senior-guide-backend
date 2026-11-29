package edu.bench.hybrid;

import edu.bench.common.AiPick;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;
import reactor.util.retry.Retry;

/**
 * AI 서비스 부르는 곳(WebFlux 판). WebClient = 논블로킹 HTTP 도구.
 *  - 시간 제한 .timeout(8초) : 넘으면 TimeoutException
 *  - 재시도 .retryWhen(1번) : 시간 초과 · 연결 오류일 때만
 *  - block() 을 절대 안 부름 (부르면 이벤트 루프 스레드가 막혀 서버 전체가 멈춤)
 *
 * ⚠ 연결 풀 함정(결과.md 참고, Reactor Netty 1.1.22 에서 확인):
 *   - HttpClient.create() 의 전역 기본 풀 = 연결 최대 500 + 대기 줄 1000.
 *     → 동시 AI 호출 500 넘으면 줄 서서 느려지고, 1500 넘으면 PoolAcquirePendingLimitException 오류.
 *   - ConnectionProvider.builder("이름") 로 풀을 만들고 maxConnections 를 안 적으면
 *     연결 최대 = max(CPU수, 8) × 2 (이 노트북 24개)뿐 → 동시 200명에서 바로 막힘.
 *   그래서 guide.ai.pool-max 로 직접 정함. 0 = 전역 기본 풀, -1 = 이름 붙인 풀 + 최대값 안 적음(함정 재현용).
 */
@Component
public class AiClient {

    private final WebClient web;
    private final Duration timeout;
    private final int retries;

    public AiClient(WebClient.Builder builder,
                    @Value("${guide.ai.base-url}") String baseUrl,
                    @Value("${guide.ai.timeout-ms}") long timeoutMs,
                    @Value("${guide.ai.retries}") int retries,
                    @Value("${guide.ai.pool-max}") int poolMax) {
        HttpClient http;
        if (poolMax > 0) {
            http = HttpClient.create(ConnectionProvider.builder("ai")
                    .maxConnections(poolMax)                     // AI 서버로 동시에 열 연결 수
                    .pendingAcquireMaxCount(-1)                  // 대기 줄 무제한
                    .pendingAcquireTimeout(Duration.ofSeconds(10))
                    .build());
        } else if (poolMax == 0) {
            http = HttpClient.create();                          // 전역 기본 풀(500 + 대기 1000)
        } else {
            http = HttpClient.create(ConnectionProvider.builder("ai-unsized").build());  // 함정: 24개
        }
        this.web = builder.baseUrl(baseUrl).clientConnector(new ReactorClientHttpConnector(http)).build();
        this.timeout = Duration.ofMillis(timeoutMs);
        this.retries = retries;
    }

    public Mono<AiPick.Response> pick(AiPick.Request req) {
        return web.post().uri("/ai/v1/pick").bodyValue(req)
                .retrieve().bodyToMono(AiPick.Response.class)     // 아직 안 보냄. 누가 구독하면 그때 보냄
                .timeout(timeout)
                .retryWhen(Retry.max(retries).filter(e ->
                        e instanceof TimeoutException || e instanceof WebClientRequestException))
                .onErrorMap(AiClient::isTimeout, e -> new AiTimeoutException());
    }

    private static boolean isTimeout(Throwable e) {
        return e instanceof TimeoutException
                || (e.getCause() != null && e.getCause() instanceof TimeoutException);
    }

    public static class AiTimeoutException extends RuntimeException {}
}
