package com.dotori.account.sms;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 아무 데도 보내지 않는 모의 문자. dotori.sms.provider가 없거나 mock이면 이것. 진짜 업체는 C2에서 다른 값으로 켠다.
 * 번호 · 인증번호는 로그에 안 남기고 「보냈다」와 글자 수만 남긴다. 개발 중 인증번호는 고정 번호(dev-fixed-code)로 안다.
 */
@Component
@ConditionalOnProperty(name = "dotori.sms.provider", havingValue = "mock", matchIfMissing = true)
public class MockSmsSender implements SmsSender {

    private static final Logger log = LoggerFactory.getLogger(MockSmsSender.class);

    @Override
    public void send(String phoneNumber, String text) {
        log.info("mock sms sent (not delivered) chars={}", text.length());
    }
}
