package com.dotori.guide.flow;

import com.dotori.guide.api.GuideDtos.Goal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;

/** C2 Goal(package · version · task · slots)과 C1 Goal(package · task · slots) 사이 변환. */
final class Goals {

    private static final Map<String, String> APP_NAMES = Map.of(
            "com.korail.talk", "코레일톡");

    private Goals() {
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> fromNode(ObjectMapper mapper, JsonNode goal) {
        if (goal == null || goal.isNull() || !goal.isObject()) {
            return null;
        }
        return mapper.convertValue(goal, LinkedHashMap.class);
    }

    @SuppressWarnings("unchecked")
    static Goal toC1(Map<String, Object> goal) {
        // C1 Goal은 package · task가 모두 필수. 앱이나 할 일을 되묻는 중(C2 package 또는 task null)이면
        // 세션에는 부분 목표를 두고 C1 응답에는 goal을 싣지 않는다(통합 뒤 수정 · 우진님 #31 리뷰)
        if (goal == null || goal.get("package") == null || goal.get("task") == null) {
            return null;
        }
        Object slots = goal.get("slots");
        return new Goal((String) goal.get("package"), (String) goal.get("task"),
                slots instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of());
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> slotsOf(Map<String, Object> goal) {
        Object slots = goal == null ? null : goal.get("slots");
        return slots instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    static String packageOf(Map<String, Object> goal) {
        return goal == null ? null : (String) goal.get("package");
    }

    static String appName(String pkg) {
        return APP_NAMES.getOrDefault(pkg, "앱");
    }

    /** 「코레일톡을 열게요」: 받침이 있으면 을, 없으면 를. */
    static String openSay(String pkg) {
        String name = appName(pkg);
        char last = name.charAt(name.length() - 1);
        boolean batchim = last >= 0xAC00 && last <= 0xD7A3 && (last - 0xAC00) % 28 != 0;
        return name + (batchim ? "을" : "를") + " 열게요";
    }
}
