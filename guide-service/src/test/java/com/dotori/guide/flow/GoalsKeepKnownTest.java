package com.dotori.guide.flow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 되묻는 중 목표 이어 붙이기: 앱이 바뀌는 모든 조합(우진님 #39 12/24).
 * 앱 = 지원 앱 주소(P:) 또는 목록 밖 앱 이름(N:), 둘 다 없으면 「-」.
 * 앱이 다른 것으로 바뀌면 앞의 할 일 · 값을 버리고, 모르거나 같으면 이어 붙인다.
 */
class GoalsKeepKnownTest {
    private static final JsonNode NO_CHANGES = JsonNodeFactory.instance.arrayNode();

    @ParameterizedTest(name = "{0} 다음 {1} → 앱 {2}, 할 일 유지 {3}")
    @CsvSource({
            "-,-,-,true", "-,P:a,P:a,true", "-,N:x,N:x,true",
            "P:a,-,P:a,true", "P:a,P:a,P:a,true", "P:a,P:b,P:b,false", "P:a,N:x,N:x,false",
            "N:x,-,N:x,true", "N:x,N:x,N:x,true", "N:x,N:y,N:y,false", "N:x,P:a,P:a,false"})
    void appChangeDropsOldJob(String known, String ai, String app, boolean keepsJob) {
        // 앱만 되묻던 중(keepTask)이든 아니든 결과가 같아야 함
        for (boolean keepTask : new boolean[] {false, true}) {
            Map<String, Object> merged = Goals.keepKnown(goal(known, "cancel_order", Map.of("arrival", "부산")),
                    goal(ai, null, Map.of()), NO_CHANGES, keepTask);
            assertThat(appOf(merged)).isEqualTo(app);
            assertThat(Goals.twoApps(merged)).isFalse();
            assertThat(merged.get("task")).isEqualTo(keepsJob ? "cancel_order" : null);
            assertThat(Goals.slotsOf(merged)).isEqualTo(keepsJob ? Map.of("arrival", "부산") : Map.of());
        }
    }

    /** 앱 이름만 알다가 AI가 앱을 비운 답을 거쳐 지원 앱이 정해져도 옛 앱의 할 일이 옮겨 가지 않음. */
    @Test
    void oldAppJobDoesNotLeakThroughEmptyAnswer() {
        Map<String, Object> first = goal("N:x", "cancel_order", Map.of());
        Map<String, Object> second = Goals.keepKnown(first, goal("-", null, Map.of()), NO_CHANGES, true);
        Map<String, Object> third = Goals.keepKnown(second, goal("P:a", null, Map.of()), NO_CHANGES, true);
        assertThat(appOf(third)).isEqualTo("P:a");
        assertThat(third.get("task")).isNull();
    }

    private static Map<String, Object> goal(String app, String task, Map<String, Object> slots) {
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("package", app.startsWith("P:") ? app.substring(2) : null);
        g.put("version", null);
        g.put("task", task);
        g.put("slots", slots);
        if (app.startsWith("N:")) {
            g.put("app_name", app.substring(2));
        }
        return g;
    }

    private static String appOf(Map<String, Object> g) {
        return g.get("package") != null ? "P:" + g.get("package")
                : g.get("app_name") != null ? "N:" + g.get("app_name") : "-";
    }
}
