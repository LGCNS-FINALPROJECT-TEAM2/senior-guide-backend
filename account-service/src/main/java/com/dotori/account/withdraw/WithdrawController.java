package com.dotori.account.withdraw;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 계약 C1 DELETE /v1/account. 누구를 지울지는 출입증의 sub만 쓴다. 두 번 확인하는 것은 앱이 한다.
 * X-App-Version 426과 429 한도는 아직 안 함(다른 계정 주소와 같은 상태).
 */
@RestController
class WithdrawController {

    private final WithdrawService service;

    WithdrawController(WithdrawService service) {
        this.service = service;
    }

    @DeleteMapping("/v1/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@AuthenticationPrincipal Jwt token) {
        service.withdraw(token.getSubject());
    }
}
