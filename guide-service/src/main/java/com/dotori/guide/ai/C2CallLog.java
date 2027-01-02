package com.dotori.guide.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * C2 호출 한 번 = 기록 한 줄 (C4 `c2_call_log`). 로그 이름 `c2_call_log`, JSON 한 줄.
 * 화면 글자 · 말 원문 · 후보 글자 · 좌표는 남기지 않는다. 숫자 · 번호 · 이름표만.
 * job_id는 세션 · 화면 번호가 들어 있어 SHA-256 앞 16글자로 바꿔 남긴다. 같은 작업은 같은 값이라 다시 하기는 묶어 볼 수 있다.
 */
public final class C2CallLog {

    static final Logger LOG = LoggerFactory.getLogger("c2_call_log");

    private C2CallLog() {
    }

    /** 기록할 칸을 만든다. response는 성공일 때만, errorBody는 실패 응답(C2 ErrorOutput)을 읽었을 때만. */
    static Map<String, Object> entry(String operation, AiHeaders h, String requestId, Map<String, Object> input,
                                     JsonNode response, JsonNode errorBody, Integer httpStatus, String errorCode,
                                     long serverWaitMs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("trace_id", h.traceId());
        m.put("job_id", hashJobId(h.jobId()));
        m.put("request_id", requestId);
        m.put("attempt", h.attempt());
        m.put("operation", operation);
        m.put("http_status", httpStatus);
        m.put("error_code", errorCode);
        JsonNode meta = response != null ? response.path("meta")
                : errorBody != null ? errorBody.path("meta") : null;
        m.put("latency_ms", number(meta, "latency_ms"));
        m.put("llm_latency_ms", number(meta, "llm_latency_ms"));
        m.put("input_tokens", number(meta, "input_tokens"));
        m.put("output_tokens", number(meta, "output_tokens"));
        m.put("model", text(meta, "model"));
        m.put("prompt_version", text(meta, "prompt_version"));
        m.put("server_wait_ms", serverWaitMs);
        if ("pick".equals(operation)) {
            m.put("step", input.get("step"));
            m.put("candidate_count", input.get("candidates") instanceof List<?> c ? c.size() : null);
            m.put("history_count", input.get("history") instanceof List<?> hs ? hs.size() : null);
            if (response != null) {
                m.put("action", text(response, "action"));
                m.put("pick", number(response, "pick"));
                m.put("alt_pick", number(response, "alt_pick"));
                m.put("confidence", score(response, "confidence"));
                m.put("model_confidence", score(response, "model_confidence"));   // AI 코드가 점수를 바꿨을 때의 원래 값(C2 0.7.2)
                m.put("blocked_reason", text(response.path("blocked"), "reason"));
            }
        } else if ("intent".equals(operation) && response != null) {
            m.put("status", text(response, "status"));
            m.put("kind", text(response, "kind"));
            m.put("out_of_scope_reason", text(response.path("out_of_scope"), "reason"));
        }
        return m;
    }

    static void write(ObjectMapper mapper, Map<String, Object> entry) {
        try {
            LOG.info(mapper.writeValueAsString(entry));
        } catch (Exception e) {
            LOG.warn("c2_call_log write failed: {}", e.getClass().getSimpleName());
        }
    }

    /** 로그에 세션 · 작업 번호를 원문 대신 남길 때 쓰는 값(SHA-256 앞 16글자). */
    public static String hashJobId(String jobId) {
        if (jobId == null) {
            return null;
        }
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(jobId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    private static Long number(JsonNode n, String field) {
        if (n == null || !n.path(field).isNumber()) {
            return null;
        }
        return n.path(field).asLong();
    }

    private static Double score(JsonNode n, String field) {
        return n.path(field).isNumber() ? n.path(field).asDouble() : null;
    }

    private static String text(JsonNode n, String field) {
        if (n == null || !n.path(field).isTextual()) {
            return null;
        }
        return n.path(field).asText();
    }
}
