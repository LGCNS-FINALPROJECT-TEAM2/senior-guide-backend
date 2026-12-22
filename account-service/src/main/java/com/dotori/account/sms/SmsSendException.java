package com.dotori.account.sms;

/** 문자 업체 장애 · 시간 초과. 메시지에 휴대폰 번호 · 문자 내용을 넣지 않는다. */
public class SmsSendException extends RuntimeException {
    public SmsSendException(String message) {
        super(message);
    }
}
