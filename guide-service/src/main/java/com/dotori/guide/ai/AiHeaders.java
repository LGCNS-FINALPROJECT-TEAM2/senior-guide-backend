package com.dotori.guide.ai;

/** C2 요청 헤더. jobId는 판단 작업 하나(다시 해도 같음), attempt는 1부터. */
public record AiHeaders(String traceId, String jobId, int attempt, long timeoutMs) {
}
