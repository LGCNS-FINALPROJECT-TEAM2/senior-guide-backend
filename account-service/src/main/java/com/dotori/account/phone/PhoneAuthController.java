package com.dotori.account.phone;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 계약 C1 /v1/auth/phone/code · /v1/auth/phone/verify (0.13.0에서 생김, 0.16.1 기준). 출입증 없이 부른다.
 * 여기서는 모양만 검사하고, 판단은 전부 PhoneCodeService.
 * X-App-Version 426은 아직 안 함: 최소 지원 판 값이 미정(C1 AppVersion 「값 미정」).
 */
@RestController
class PhoneAuthController {

    /** C1 PhoneCodeRequest. phoneNumber = 010 + 숫자 8자리, 줄(-) · 띄어쓰기 없음(C1 PhoneNumber). */
    record PhoneCodeRequest(
            @NotNull @Pattern(regexp = "^010[0-9]{8}$") String phoneNumber,
            @NotBlank String appVersion) {}

    /** C1 PhoneCodeResponse. 가입한 번호인지는 담지 않음. */
    record PhoneCodeResponse(String verifyId, long codeExpiresIn, long resendAfterMs) {}

    /** C1 PhoneCodeConfirm. */
    record PhoneCodeConfirm(
            @NotNull @Size(min = 1, max = 64) String verifyId,
            @NotNull @Pattern(regexp = "^[0-9]{6}$") String code) {}

    /** C1 PhoneVerifyResult. */
    record PhoneVerifyResult(String phoneVerifyToken, boolean registered, long expiresIn) {}

    private final PhoneCodeService service;

    PhoneAuthController(PhoneCodeService service) {
        this.service = service;
    }

    @PostMapping("/v1/auth/phone/code")
    PhoneCodeResponse code(@Valid @RequestBody PhoneCodeRequest req) {
        var r = service.sendCode(req.phoneNumber());
        return new PhoneCodeResponse(r.verifyId(), r.codeExpiresInSeconds(), r.resendAfterMs());
    }

    @PostMapping("/v1/auth/phone/verify")
    PhoneVerifyResult verify(@Valid @RequestBody PhoneCodeConfirm req) {
        var r = service.verify(req.verifyId(), req.code());
        return new PhoneVerifyResult(r.phoneVerifyToken(), r.registered(), r.expiresInSeconds());
    }
}
