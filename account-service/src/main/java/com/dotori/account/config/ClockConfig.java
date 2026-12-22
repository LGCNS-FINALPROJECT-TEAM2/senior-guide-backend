package com.dotori.account.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 시각은 늘 이 시계에서. 시험은 시계를 바꿔 끼워 「10분 지남」 같은 일을 기다리지 않고 본다. */
@Configuration
class ClockConfig {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
