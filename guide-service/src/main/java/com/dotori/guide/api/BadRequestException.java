package com.dotori.guide.api;

/** 계약 모양은 맞지만 뜻이 틀린 요청(예: 새 발언인데 input 없음) → 400 BAD_REQUEST. */
public class BadRequestException extends RuntimeException {
    public BadRequestException(String message) {
        super(message);
    }
}
