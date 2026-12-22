package com.dotori.account.api;

import org.springframework.http.HttpStatus;

/**
 * 계약 C1 ErrorResponse로 나갈 오류. code는 C1 ErrorResponse.error.code 목록의 값만 쓴다.
 * retryAfterSeconds가 있으면 Retry-After 헤더로 나간다(429 · 503).
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Long retryAfterSeconds;

    public ApiException(HttpStatus status, String code, String message, Long retryAfterSeconds) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
