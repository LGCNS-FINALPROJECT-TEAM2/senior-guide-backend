package com.dotori.account.phone;

import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * application.yaml의 dotori.phone.* 묶음. 숫자 뜻은 C4 phone_code와 같다.
 * hmacKey · devFixedCode · appHash는 환경 변수에서 오고, 비어 있으면 빈 문자열이다.
 */
@ConfigurationProperties(prefix = "dotori.phone")
public record PhoneProperties(
        Duration codeTtl,
        int maxWrong,
        Duration block,
        Duration resendInterval,
        int dailyPerPhone,
        Duration verifyTokenTtl,
        ZoneId dayZone,
        String hmacKey,
        String devFixedCode,
        String appHash) {
}
