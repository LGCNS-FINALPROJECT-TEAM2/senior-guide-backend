package com.dotori.guide.flow;

import com.dotori.guide.api.GuideDtos.Goal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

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

    /** C2 Goal 모양(필수 네 칸 · 자료형)에 맞지 않으면 틀린 칸 이름, 맞으면 null. 값은 로그에 남지 않게 돌려주지 않는다. */
    static String wrongShape(JsonNode goal) {
        if (!goal.isObject()) {
            return "goal";
        }
        for (String key : new String[] {"package", "version", "task"}) {
            // 칸은 꼭 있고 값만 null일 수 있음. 빠진 칸은 null과 다름
            if (!goal.has(key) || !(goal.get(key).isTextual() || goal.get(key).isNull())) {
                return "goal." + key;
            }
        }
        if (!goal.path("slots").isObject()) {
            return "goal.slots";
        }
        JsonNode name = goal.path("app_name");
        if (name.isMissingNode() || name.isNull()) {
            return null;
        }
        // 앱은 package와 app_name 중 하나로만(C2 0.7.0 · 우진님 #39 12/23): 둘 다 저장하면 /pick에 app_name까지 감
        return name.isTextual() && !name.asText().isBlank() && goal.get("package").isNull() ? null : "goal.app_name";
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

    /**
     * 되묻는 중에 온 AI 목표에 앞에서 알아낸 앱 · 할 일 · 값을 이어 붙인다. AI가 새로 준 값이 먼저고, 비운 칸만 채운다.
     * 앱이나 할 일이 다른 것으로 바뀌었으면 다른 요청이라 AI 목표 그대로. 앱은 package 또는 목록 밖 앱
     * 이름(app_name)이고, 둘 사이로 바뀐 것도 앱이 바뀐 것(C2 S12, 우진님 #39 12/24). AI가 앱을 비웠으면 앞의 앱을 그대로 둠.
     * keepTask면(앱만 되묻던 중) 할 일이 달라져도 앞의 할 일을 지킨다: 다음 ready에서 할 일 바뀜 검사가 잡게(실기기 시험 09-A).
     */
    static Map<String, Object> keepKnown(Map<String, Object> known, Map<String, Object> ai, JsonNode changes,
                                         boolean keepTask) {
        if (known == null || ai == null) {
            return ai == null ? known : ai;
        }
        boolean taskChanged = differs(known.get("task"), ai.get("task"));
        if (appChanged(known, ai) || (taskChanged && !keepTask)) {
            return ai;
        }
        Map<String, Object> goal = new LinkedHashMap<>(ai);
        for (String k : new String[] {"package", "version", "task", "app_name"}) {
            if (goal.get(k) == null && known.get(k) != null) {
                goal.put(k, known.get(k));
            }
        }
        if (taskChanged) {
            goal.put("task", known.get("task"));
            goal.put("slots", slotsOf(known));
            return goal;
        }
        Map<String, Object> slots = new LinkedHashMap<>(slotsOf(known));
        for (JsonNode c : changes) {
            // 어르신이 뺀 값은 되살리지 않음
            if ("remove".equals(c.path("op").asText())) {
                slots.remove(c.path("slot").asText());
            }
        }
        slotsOf(ai).forEach((k, v) -> {
            if (v != null) {
                slots.put(k, v);
            }
        });
        goal.put("slots", slots);
        return goal;
    }

    /** 두 목표가 모두 앱(package 또는 app_name)을 알고 그 앱이 서로 다름. */
    private static boolean appChanged(Map<String, Object> a, Map<String, Object> b) {
        return hasApp(a) && hasApp(b) && !sameApp(a, b);
    }

    private static boolean hasApp(Map<String, Object> goal) {
        return goal.get("package") != null || goal.get("app_name") != null;
    }

    static boolean sameApp(Map<String, Object> a, Map<String, Object> b) {
        return Objects.equals(a.get("package"), b.get("package"))
                && Objects.equals(a.get("app_name"), b.get("app_name"));
    }

    private static boolean differs(Object a, Object b) {
        return a != null && b != null && !a.equals(b);
    }

    /** 앱 주소(package)와 목록 밖 앱 이름(app_name)이 같이 있음. 하나만 있어야 함(C2 S12). */
    static boolean twoApps(Map<String, Object> goal) {
        return goal != null && goal.get("package") != null && goal.get("app_name") != null;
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
