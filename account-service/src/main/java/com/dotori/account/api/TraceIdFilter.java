package com.dotori.account.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청마다 추적 번호(X-Trace-Id)를 만들어 응답 헤더 · 오류 본문 · 로그에 잇는다(C1 0.16.1 모든 응답에 X-Trace-Id).
 * 안내 서비스의 같은 이름 필터와 같은 규칙. 로그에는 경로 · 상태 · 걸린 시간만, 본문(휴대폰 번호)은 남기지 않는다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TraceIdFilter.class);
    private static final String KEY = "traceId";

    public static String current() {
        String id = MDC.get(KEY);
        return id != null ? id : "no-trace";
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        MDC.put(KEY, traceId);
        response.setHeader("X-Trace-Id", traceId);
        long t0 = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            if (request.getRequestURI().startsWith("/v1/")) {
                log.info("trace={} path={} status={} ms={}", traceId, request.getRequestURI(), response.getStatus(),
                        (System.nanoTime() - t0) / 1_000_000);
            }
            MDC.remove(KEY);
        }
    }
}
