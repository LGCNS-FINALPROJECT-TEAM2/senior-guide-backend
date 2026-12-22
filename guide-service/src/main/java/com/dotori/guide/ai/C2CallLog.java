package com.dotori.guide.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * C2 호출 한 번 = 기록 한 줄 (C4 `c2_call_log`). 로그 이름 `c2_call_log`, JSON 한 줄.
 * 화면 글자 · 말 원문 · 후보 글자 · 좌표는 남기지 않는다. 숫자 · 번호 · 이름표만.
 */
final class C2CallLog {

    static final Logger LOG = LoggerFactory.getLogger("c2_call_log");

    private C2CallLog() {
    }

    /** 기록할 칸을 만든다. response는 성공일 때만, 실패면 null. */
    static Map<String, Object> entry(String operation, AiHeaders h, String requestId, Map<String, Object> input,
                                     JsonNode response, Integer httpStatus, String errorCode, long serverWaitMs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("trace_id", h.traceId());
        m.put("job_id", h.jobId());
        m.put("request_id", requestId);
        m.put("attempt", h.attempt());
        m.put("operation", operation);
        m.put("http_status", httpStatus);
        m.put("error_code", errorCode);
        JsonNode meta = response == null ? null : response.path("meta");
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
                m.put("confidence", response.path("confidence").isNumber() ? response.path("confidence").asDouble() : null);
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

    private static Long number(JsonNode n, String field) {
        if (n == null || !n.path(field).isNumber()) {
            return null;
        }
        return n.path(field).asLong();
    }

    private static String text(JsonNode n, String field) {
        if (n == null || !n.path(field).isTextual()) {
            return null;
        }
        return n.path(field).asText();
    }
}
