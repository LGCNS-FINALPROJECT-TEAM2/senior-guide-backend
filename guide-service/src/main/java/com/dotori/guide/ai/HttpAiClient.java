package com.dotori.guide.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** C2를 HTTP로 부른다. 다시 하기는 여기서 하지 않고 AiJobRunner 한 곳에서 정한다. */
@Component
class HttpAiClient implements AiClient {

    private final RestClient intentClient;
    private final RestClient pickClient;
    private final ObjectMapper mapper;
    private final boolean callLog;

    HttpAiClient(@Value("${dotori.ai.intent-base-url}") String intentBaseUrl,
                 @Value("${dotori.ai.pick-base-url}") String pickBaseUrl,
                 @Value("${dotori.ai.job-deadline}") Duration deadline,
                 @Value("${dotori.ai.call-log:true}") boolean callLog,
                 ObjectMapper mapper) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(deadline);
        this.intentClient = RestClient.builder().baseUrl(intentBaseUrl).requestFactory(factory).build();
        this.pickClient = RestClient.builder().baseUrl(pickBaseUrl).requestFactory(factory).build();
        this.mapper = mapper;
        this.callLog = callLog;
    }

    @Override
    public JsonNode intent(Map<String, Object> input, AiHeaders headers) {
        return post(intentClient, "intent", "/ai/v1/intent", input, headers);
    }

    @Override
    public JsonNode pick(Map<String, Object> input, AiHeaders headers) {
        return post(pickClient, "pick", "/ai/v1/pick", input, headers);
    }

    /**
     * 부를 때마다 C4 `c2_call_log` 한 줄(성공 · 실패 모두). 기록이 실패해도 안내는 그대로.
     * HTTP 상태는 받은 응답의 실제 값, 실패 응답도 C2 ErrorOutput.meta의 시간 · 토큰을 남긴다(12/22 우진님 #37 리뷰).
     */
    private JsonNode post(RestClient client, String operation, String path, Map<String, Object> body, AiHeaders h) {
        String requestId = UUID.randomUUID().toString();
        long start = System.nanoTime();
        JsonNode out = null;
        JsonNode errorBody = null;
        Integer status = null;
        String error = null;
        try {
            Answer res = client.post().uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Trace-Id", h.traceId())
                    .header("X-Job-Id", h.jobId())
                    .header("X-Request-Id", requestId)
                    .header("X-Attempt", String.valueOf(h.attempt()))
                    .header("X-Timeout-Ms", String.valueOf(h.timeoutMs()))
                    .body(body)
                    .exchange((request, response) -> read(response));
            status = res.status().value();
            if (res.stopped()) {
                // 머리말은 왔는데 본문을 읽다가 끊김(상태가 200이든 503이든). 받은 상태값은 호출 기록에 남긴다(우진님 #42 12/23)
                error = "CLIENT_ERROR";
                throw new AiCallException("CLIENT_ERROR", false, "ai body read failed", true);
            }
            JsonNode parsed = readQuietly(res.body());
            if (res.status().isError()) {
                errorBody = parsed;
                AiCallException ex = toAiError(status, parsed);
                error = ex.code();
                throw ex;
            }
            if (parsed == null || !parsed.isObject()) {
                // 전에는 읽기 실패가 그대로 올라가 작업 실행기에서 CLIENT_ERROR가 됐음. 같은 코드로 두고 기록만 맞춤
                error = "CLIENT_ERROR";
                throw new AiCallException("CLIENT_ERROR", false, "ai body unreadable");
            }
            out = parsed;
            return out;
        } catch (ResourceAccessException e) {
            error = "CONNECTION";
            boolean readTimeout = e.getCause() instanceof HttpTimeoutException
                    && !(e.getCause() instanceof HttpConnectTimeoutException);
            throw new AiCallException("CONNECTION", true, "ai unreachable: " + e.getMessage(), readTimeout);
        } finally {
            if (callLog) {
                long waitMs = (System.nanoTime() - start) / 1_000_000;
                C2CallLog.write(mapper, C2CallLog.entry(operation, h, requestId, body, out, errorBody,
                        status, error, waitMs));
            }
        }
    }

    /** 받은 응답 한 건. stopped면 머리말만 다 받고 본문은 끝까지 못 읽음. */
    private record Answer(HttpStatusCode status, byte[] body, boolean stopped) {
    }

    /** RestClient의 기본 오류 처리는 본문을 못 읽어도 빈 본문으로 넘겨 끝까지 받은 오류와 구분되지 않으므로 직접 읽는다. */
    private static Answer read(ClientHttpResponse response) throws IOException {
        HttpStatusCode status = response.getStatusCode();
        try {
            return new Answer(status, response.getBody().readAllBytes(), false);
        } catch (IOException e) {
            return new Answer(status, new byte[0], true);
        }
    }

    private JsonNode readQuietly(byte[] body) {
        try {
            return body.length == 0 ? null : mapper.readTree(body);
        } catch (IOException e) {
            return null;
        }
    }

    private AiCallException toAiError(int code, JsonNode parsed) {
        if (parsed == null || !parsed.path("error").isObject()) {
            return new AiCallException("HTTP_" + code, false, "ai error body unreadable");
        }
        JsonNode err = parsed.path("error");
        return new AiCallException(err.path("code").asText("HTTP_" + code),
                err.path("retryable").asBoolean(false), "ai error " + code);
    }
}
