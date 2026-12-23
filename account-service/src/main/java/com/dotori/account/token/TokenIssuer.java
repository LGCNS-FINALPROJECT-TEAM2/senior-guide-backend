package com.dotori.account.token;

/**
 * 출입증(accessToken) · 새로 받기 표(refreshToken) 발급(C1 AuthTokenResponse). 가입 · 로그인과 같은 트랜잭션 안에서 부른다.
 * 구현 = {@link JwtTokenIssuer}.
 */
public interface TokenIssuer {

    record Issued(String accessToken, String refreshToken, long expiresInSeconds) {}

    Issued issue(String accountId);
}
