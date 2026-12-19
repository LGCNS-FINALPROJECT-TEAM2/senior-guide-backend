package com.dotori.guide.api;

import com.dotori.guide.api.GuideDtos.EndRequest;
import com.dotori.guide.api.GuideDtos.EndResponse;
import com.dotori.guide.api.GuideDtos.IntentRequest;
import com.dotori.guide.api.GuideDtos.IntentResponse;
import com.dotori.guide.api.GuideDtos.NextRequest;
import com.dotori.guide.api.GuideDtos.NextResponse;
import com.dotori.guide.flow.EndFlow;
import com.dotori.guide.flow.IntentFlow;
import com.dotori.guide.flow.NextFlow;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 앱 → 안내 서버 입구(계약 C1 0.11.0 guideIntent · guideNext · guideEnd).
 * 판단은 Flow에 넘긴다. 계정 번호는 출입증의 sub만 쓴다.
 */
@RestController
@RequestMapping("/v1/guide")
class GuideController {

    private final IntentFlow intent;
    private final NextFlow next;
    private final EndFlow end;

    GuideController(IntentFlow intent, NextFlow next, EndFlow end) {
        this.intent = intent;
        this.next = next;
        this.end = end;
    }

    @PostMapping("/intent")
    IntentResponse intent(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody IntentRequest req) {
        return intent.handle(jwt.getSubject(), TraceIdFilter.current(), req);
    }

    @PostMapping("/next")
    NextResponse next(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NextRequest req) {
        return next.handle(jwt.getSubject(), TraceIdFilter.current(), req);
    }

    @PostMapping("/end")
    EndResponse end(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody EndRequest req) {
        return end.handle(jwt.getSubject(), req);
    }
}
