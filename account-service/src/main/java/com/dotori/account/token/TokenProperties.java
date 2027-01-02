package com.dotori.account.token;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** application.yaml의 dotori.token.* 묶음(12/22 우석님 확정: RS256 · 15분 · 30일). */
@ConfigurationProperties(prefix = "dotori.token")
public record TokenProperties(String issuer, Duration accessTtl, Duration refreshTtl, Duration refreshReuseGrace, String privateKey) {
}
