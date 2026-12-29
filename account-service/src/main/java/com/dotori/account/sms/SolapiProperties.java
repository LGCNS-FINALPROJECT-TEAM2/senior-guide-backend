package com.dotori.account.sms;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** application.yaml의 dotori.sms.solapi.* 묶음. provider가 solapi일 때만 쓴다. 키 세 개는 환경 변수에서 온다. */
@ConfigurationProperties(prefix = "dotori.sms.solapi")
public record SolapiProperties(
        String baseUrl,
        String apiKey,
        String apiSecret,
        String from,
        Duration connectTimeout,
        Duration timeout) {

    /** 비밀값과 발신 번호가 로그에 찍히지 않게 이름만. */
    @Override
    public String toString() {
        return "SolapiProperties[redacted]";
    }
}
