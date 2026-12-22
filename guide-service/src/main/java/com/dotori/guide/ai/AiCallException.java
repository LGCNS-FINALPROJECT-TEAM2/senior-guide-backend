package com.dotori.guide.ai;

/** C2 실패 응답 하나. code = C2 error.code(연결 실패는 CONNECTION). */
public class AiCallException extends RuntimeException {

    private final String code;
    private final boolean retryable;

    public AiCallException(String code, boolean retryable, String message) {
        super(message);
        this.code = code;
        this.retryable = retryable;
    }

    public String code() { return code; }
    public boolean retryable() { return retryable; }
}
