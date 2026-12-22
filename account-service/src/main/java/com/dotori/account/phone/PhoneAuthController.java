package com.dotori.account.phone;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 계약 C1 /v1/auth/phone/code · verify · signup · login (0.13.0에서 생김, 0.16.1 기준). 출입증 없이 부른다.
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

    /**
     * C1 PhoneAuthRequest(signup · login 공통). 이름 · 비밀번호 칸은 없음: 모르는 칸이 오면 400(예시 bad07 「이름을 보냄」).
     * Spring 기본은 모르는 칸을 버리므로 여기서 모아 검사한다.
     */
    static final class PhoneAuthRequest {
        @NotNull @Pattern(regexp = "^010[0-9]{8}$") public String phoneNumber;
        @NotNull @Size(min = 1, max = 512) public String phoneVerifyToken;
        @NotBlank public String appVersion;
        private boolean unknownField;

        @JsonAnySetter
        void other(String name, Object value) {
            unknownField = true;
        }

        @AssertTrue
        boolean isOnlyKnownFields() {
            return !unknownField;
        }
    }

    /** C1 AuthTokenResponse. */
    record AuthTokenResponse(String accountId, String accessToken, String refreshToken, long expiresIn) {}

    private final PhoneCodeService service;
    private final PhoneAccountService accounts;

    PhoneAuthController(PhoneCodeService service, PhoneAccountService accounts) {
        this.service = service;
        this.accounts = accounts;
    }

    @PostMapping("/v1/auth/phone/signup")
    AuthTokenResponse signup(@Valid @RequestBody PhoneAuthRequest req) {
        return tokens(accounts.signup(req.phoneNumber, req.phoneVerifyToken));
    }

    @PostMapping("/v1/auth/phone/login")
    AuthTokenResponse login(@Valid @RequestBody PhoneAuthRequest req) {
        return tokens(accounts.login(req.phoneNumber, req.phoneVerifyToken));
    }

    private static AuthTokenResponse tokens(PhoneAccountService.Signed s) {
        var t = s.tokens();
        return new AuthTokenResponse(s.accountId(), t.accessToken(), t.refreshToken(), t.expiresInSeconds());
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
