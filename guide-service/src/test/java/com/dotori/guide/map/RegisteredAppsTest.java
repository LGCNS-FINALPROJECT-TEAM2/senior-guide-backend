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
        assertThat(new RegisteredApps(false, NAMES).toC2(List.of("com.korail.talk"))).isNull();
    }

    @Test
    void nullMeansNoInfoAndEmptyStaysEmpty() {
        RegisteredApps apps = new RegisteredApps(true, NAMES);
        assertThat(apps.toC2(null)).isNull();
        assertThat(apps.toC2(List.of())).isEmpty();
    }

    @Test
    void unknownAppsAreDropped() {
        RegisteredApps apps = new RegisteredApps(true, NAMES);
        assertThat(apps.toC2(Arrays.asList("com.unknown.app", "com.korail.talk")))
                .containsExactly(Map.of("package", "com.korail.talk", "name", "코레일톡"));
    }
}
