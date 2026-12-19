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
        // 앱을 되묻는 중(C2 package null)은 C1 Goal(package 필수)을 어기니 goal을 싣지 않는다(통합 뒤 수정)
        if (goal == null || goal.get("package") == null) {
            return null;
        }
        Object slots = goal.get("slots");
        return new Goal((String) goal.get("package"), (String) goal.get("task"),
                slots instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of());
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
