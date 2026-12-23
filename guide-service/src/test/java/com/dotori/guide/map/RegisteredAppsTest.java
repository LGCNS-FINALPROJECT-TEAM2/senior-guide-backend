package com.dotori.guide.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RegisteredAppsTest {

    private static final Map<String, String> NAMES = Map.of("com.korail.talk", "코레일톡");

    @Test
    void offSendsNothing() {
        assertThat(new RegisteredApps(false, null, NAMES).toC2(List.of("com.korail.talk"))).isNull();
    }

    @Test
    void nullMeansNoInfoAndEmptyStaysEmpty() {
        RegisteredApps apps = new RegisteredApps(true, null, NAMES);
        assertThat(apps.toC2(null)).isNull();
        assertThat(apps.toC2(List.of())).isEmpty();
    }

    @Test
    void unknownAppsAreDropped() {
        RegisteredApps apps = new RegisteredApps(true, null, NAMES);
        assertThat(apps.toC2(Arrays.asList("com.unknown.app", "com.korail.talk")))
                .containsExactly(Map.of("package", "com.korail.talk", "name", "코레일톡"));
    }

    @Test
    void appOptionsKeepOnlyRegisteredAndInstalled() {
        RegisteredApps apps = new RegisteredApps(false, null, NAMES);
        // 등록 안 한 쿠팡은 빠짐(12/22 실기기 시험)
        assertThat(apps.appOptions(List.of("코레일톡", "쿠팡"), null)).containsExactly("코레일톡");
        // 폰이 깔린 앱을 보냈으면 그 안에서만
        assertThat(apps.appOptions(List.of("코레일톡"), List.of("com.other"))).isNull();
        assertThat(apps.appOptions(List.of("쿠팡"), null)).isNull();
        // 끄면 그대로
        assertThat(new RegisteredApps(false, false, NAMES).appOptions(List.of("코레일톡", "쿠팡"), null))
                .containsExactly("코레일톡", "쿠팡");
    }
}
