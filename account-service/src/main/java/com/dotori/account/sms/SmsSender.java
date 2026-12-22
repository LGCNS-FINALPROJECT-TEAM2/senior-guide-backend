package com.dotori.account.sms;

/**
 * 문자 보내기 구멍. 지금은 모의(MockSmsSender)만 있고, 진짜 문자 업체는 C2 작업에서 이 구멍에 끼운다.
 * 실패하면 SmsSendException을 던진다 → 503 SERVER_BUSY, 그 요청의 인증번호 줄은 저장되지 않는다.
 */
public interface SmsSender {

    /** phoneNumber = 원문(문자를 보내려면 필요). 구현은 이 값을 로그에 남기면 안 된다(SER-013). */
    void send(String phoneNumber, String text);
}
