package com.dotori.account.consent;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 계약 C1 GET · PUT /v1/account/consents. 계정 번호는 출입증의 sub만 쓴다(요청에 계정 칸이 없어 남의 것을 바꿀 길이 없음).
 * X-App-Version 426과 429 한도는 아직 안 함(휴대폰 로그인 주소와 같은 상태).
 */
@RestController
class ConsentController {

    /** C1 ConsentState: 네 항목이 한 번씩 늘 들어 있음. */
    record ConsentState(List<ConsentService.State> consents) {}

    private final ConsentService service;

    ConsentController(ConsentService service) {
        this.service = service;
    }

    @GetMapping("/v1/account/consents")
    ConsentState get(@AuthenticationPrincipal Jwt token) {
        return new ConsentState(service.get(token.getSubject()));
    }

    @PutMapping("/v1/account/consents")
    ConsentState put(@AuthenticationPrincipal Jwt token, @RequestBody JsonNode body) {
        return new ConsentState(service.put(token.getSubject(), ConsentRequest.read(body)));
    }
}
