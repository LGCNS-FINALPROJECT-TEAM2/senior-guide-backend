package com.dotori.account.token;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 계약 C1 /v1/auth/refresh · logout. 출입증 없이 부르고 새로 받기 표 자체로 확인한다.
 * X-App-Version 426과 IP별 429 한도는 아직 안 함(휴대폰 로그인 주소와 같은 상태).
 */
@RestController
class RefreshController {

    /** C1 RefreshRequest · LogoutRequest(모양이 같음). */
    record RefreshTokenBody(@NotNull @Size(min = 1, max = 2048) String refreshToken) {}

    /** C1 AuthTokenResponse. */
    record AuthTokenResponse(String accountId, String accessToken, String refreshToken, long expiresIn) {}

    private final RefreshService service;
    private final Clock clock;

    RefreshController(RefreshService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    @PostMapping("/v1/auth/refresh")
    AuthTokenResponse refresh(@Valid @RequestBody RefreshTokenBody req) {
        var r = service.refresh(req.refreshToken(), clock.instant());
        var t = r.tokens();
        return new AuthTokenResponse(r.accountId(), t.accessToken(), t.refreshToken(), t.expiresInSeconds());
    }

    @PostMapping("/v1/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@Valid @RequestBody RefreshTokenBody req) {
        service.logout(req.refreshToken());
    }
}
