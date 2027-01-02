package com.dotori.account.token;

import java.util.UUID;

/**
 * 출입증(accessToken) · 새로 받기 표(refreshToken) 발급(C1 AuthTokenResponse). 가입 · 로그인과 같은 트랜잭션 안에서 부른다.
 * 구현 = {@link JwtTokenIssuer}.
 */
public interface TokenIssuer {

    record Issued(String accessToken, String refreshToken, long expiresInSeconds) {}

    /** 가입 · 로그인: 새 세션(이 폰)의 첫 표. */
    Issued issue(String accountId);

    /** 바꿔 주기(/refresh): 같은 세션을 잇는 다음 표. */
    Issued renew(String accountId, UUID sessionId);
}
