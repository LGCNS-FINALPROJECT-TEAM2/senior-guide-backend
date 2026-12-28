package com.dotori.account.sms;

/**
 * 문자 보내기 구멍. 평소는 모의(MockSmsSender), dotori.sms.provider=solapi면 진짜로 보냄(SolapiSmsSender).
 * 확실히 안 나갔으면 SmsSendException → 503, 그 요청은 없던 일이 된다.
 * 나갔는지 모르면 SmsUnknownException → 503, 보낸 수에는 센다.
 */
public interface SmsSender {

    /** phoneNumber = 원문(문자를 보내려면 필요). 구현은 이 값을 로그에 남기면 안 된다(SER-013). */
    void send(String phoneNumber, String text);
}
