package com.dotori.account.phone;

import java.util.Set;
import org.springframework.core.env.Environment;

/**
 * 개발 · 시험용 고정 인증번호를 쓸지 정한다(결정_기록 12/19 C1a ⑤).
 *
 * 모의 문자는 실제로 오지 않아서, 앱 파트가 시험하려면 인증번호를 미리 알아야 한다. 그래서 고정 번호를 둔다.
 * 운영에서 켜지면 누구나 아무 번호로 로그인할 수 있게 되므로, dev · local · test 프로필이 아닐 때
 * 고정 번호가 설정돼 있으면 서버가 아예 뜨지 않게 한다(「조용히 무시」보다 「안 뜸」이 실수를 바로 드러냄).
 */
final class DevFixedCode {

    static final Set<String> ALLOWED_PROFILES = Set.of("dev", "local", "test");

    private DevFixedCode() {
    }

    /** @return 쓸 고정 번호, 안 쓰면 null. 쓰면 안 되는 곳에서 켜져 있으면 IllegalStateException(→ 시작 실패) */
    static String resolve(String configured, Environment env) {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        if (!configured.matches("[0-9]{6}")) {
            throw new IllegalStateException("dotori.phone.dev-fixed-code must be 6 digits");
        }
        for (String p : env.getActiveProfiles()) {
            if (ALLOWED_PROFILES.contains(p)) {
                return configured;
            }
        }
        throw new IllegalStateException(
                "dotori.phone.dev-fixed-code is set but no dev/local/test profile is active: refusing to start");
    }
}
