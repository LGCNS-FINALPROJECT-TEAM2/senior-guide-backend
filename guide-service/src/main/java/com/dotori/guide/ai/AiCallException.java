package com.dotori.guide.ai;

/** C2 실패 응답 하나. code = C2 error.code(연결 실패는 CONNECTION). */
public class AiCallException extends RuntimeException {

    private final String code;
    private final boolean retryable;
    private final boolean readStopped;

    public AiCallException(String code, boolean retryable, String message) {
        this(code, retryable, message, false);
    }

    AiCallException(String code, boolean retryable, String message, boolean readStopped) {
        super(message);
        this.code = code;
        this.retryable = retryable;
        this.readStopped = readStopped;
    }

    public String code() { return code; }
    public boolean retryable() { return retryable; }
    /** 연결은 됐는데 답을 다 읽지 못하고 끊김(읽기 제한 포함). 연결 거절 · 연결 시간 초과는 아님. */
    boolean readStopped() { return readStopped; }
}
