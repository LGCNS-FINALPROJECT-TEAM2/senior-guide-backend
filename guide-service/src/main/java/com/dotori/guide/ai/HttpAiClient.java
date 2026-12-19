package com.dotori.guide.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** C2를 HTTP로 부른다. 다시 하기는 여기서 하지 않고 AiJobRunner 한 곳에서 정한다. */
@Component
class HttpAiClient implements AiClient {

    private final RestClient intentClient;
    private final RestClient pickClient;
    private final ObjectMapper mapper;

    HttpAiClient(@Value("${dotori.ai.intent-base-url}") String intentBaseUrl,
                 @Value("${dotori.ai.pick-base-url}") String pickBaseUrl,
                 @Value("${dotori.ai.job-deadline}") Duration deadline,
                 ObjectMapper mapper) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(deadline);
        this.intentClient = RestClient.builder().baseUrl(intentBaseUrl).requestFactory(factory).build();
        this.pickClient = RestClient.builder().baseUrl(pickBaseUrl).requestFactory(factory).build();
        this.mapper = mapper;
    }

    @Override
    public JsonNode intent(Map<String, Object> input, AiHeaders headers) {
        return post(intentClient, "/ai/v1/intent", input, headers);
    }

    @Override
    public JsonNode pick(Map<String, Object> input, AiHeaders headers) {
        return post(pickClient, "/ai/v1/pick", input, headers);
    }

    private JsonNode post(RestClient client, String path, Map<String, Object> body, AiHeaders h) {
        try {
            return client.post().uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Trace-Id", h.traceId())
                    .header("X-Job-Id", h.jobId())
                    .header("X-Request-Id", UUID.randomUUID().toString())
                    .header("X-Attempt", String.valueOf(h.attempt()))
                    .header("X-Timeout-Ms", String.valueOf(h.timeoutMs()))
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw toAiError(e);
        } catch (ResourceAccessException e) {
            throw new AiCallException("CONNECTION", true, "ai unreachable: " + e.getMessage());
        }
    }

    private AiCallException toAiError(RestClientResponseException e) {
        try {
            JsonNode err = mapper.readTree(e.getResponseBodyAsString()).path("error");
            return new AiCallException(err.path("code").asText("HTTP_" + e.getStatusCode().value()),
                    err.path("retryable").asBoolean(false), "ai error " + e.getStatusCode().value());
        } catch (Exception parse) {
            return new AiCallException("HTTP_" + e.getStatusCode().value(), false, "ai error body unreadable");
        }
    }
}
