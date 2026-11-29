package edu.bench.mvc;

import edu.bench.common.AiPick;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * AI 서비스 부르는 곳(MVC 판). RestClient = Spring 6.1 의 「동기(기다리는)」 HTTP 도구.
 *  - 시간 제한: guide.ai.timeout-ms (기본 8초. 가짜 AI 느린 꼬리 5초보다 길게 → 측정은 스레드 차이만 보이게)
 *  - 재시도 1번: 시간 초과 · 연결 오류일 때만
 * 같은 코드라도 가상 스레드 모드에선 「기다리는 동안 OS 스레드를 놓아줌」 → 이 클래스는 안 바꿔도 됨.
 */
@Component
public class AiClient {

    private final RestClient rest;
    private final int retries;

    public AiClient(@Value("${guide.ai.base-url}") String baseUrl,
                    @Value("${guide.ai.timeout-ms}") long timeoutMs,
                    @Value("${guide.ai.retries}") int retries,
                    @Value("${guide.ai.client-executor:default}") String clientExecutor) {
        // JDK 기본 HttpClient: 연결 수 제한이 없어(풀 무제한) 「서버 스레드」 차이만 보임
        HttpClient.Builder b = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(1));
        // ⚠ 1회차 측정에서 발견: JDK HttpClient 는 응답 처리를 「자기 전용 스레드 통(늘어나는 풀)」에서 함
        //   → 가상 스레드 모드에서도 OS 스레드가 300개 넘게 생김. virtual 이면 그 통도 가상 스레드로 바꿈.
        if ("virtual".equals(clientExecutor)) {
            b.executor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        }
        HttpClient jdk = b.build();
        JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(jdk);
        f.setReadTimeout(Duration.ofMillis(timeoutMs));   // 응답을 이 시간 넘게 못 받으면 예외
        this.rest = RestClient.builder().baseUrl(baseUrl).requestFactory(f).build();
        this.retries = retries;
    }

    public AiPick.Response pick(AiPick.Request req) {
        RestClientException last = null;
        for (int attempt = 0; attempt <= retries; attempt++) {   // 0번째 = 첫 시도, 1번째 = 재시도
            try {
                return rest.post().uri("/ai/v1/pick").body(req)
                        .retrieve().body(AiPick.Response.class);
            } catch (ResourceAccessException e) {                  // 시간 초과 · 연결 실패
                last = e;
            }
        }
        if (last != null && last.getCause() instanceof HttpTimeoutException) {
            throw new AiTimeoutException();
        }
        throw last;
    }

    /** 시간 초과 → ApiErrorHandler 가 504 AI_TIMEOUT 으로 바꿈 */
    public static class AiTimeoutException extends RuntimeException {}
}
