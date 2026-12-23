package com.dotori.guide.flow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * AI가 적은 changes와 목표의 실제 차이가 같은지(C2 뜻 검사 S5, contracts/tools/check_semantics.py check_changes와 같은 규칙).
 * 어르신이 확인한 값과 서버에 저장되는 값이 달라지는 것을 막는다(우진님 #38 리뷰 12/22).
 */
final class GoalChanges {

    private GoalChanges() {
    }

    /**
     * 되묻는 칸은 답을 받기 전이라 값이 바뀌면 안 됨(C2 뜻 검사 S8, 우진님 #38 12/23). changes에 같이 적혀 있어도 틀림.
     *
     * @param edit 바꾸기 · 더하기면 지우거나 변경 내역에 적는 것도 틀림. 그 밖은 새 값을 넣은 것만 봄
     * @return 틀린 곳이 있으면 이유(칸 이름만), 맞으면 null
     */
    static String askedButChanged(ObjectMapper mapper, Map<String, Object> beforeSlots,
                                  Map<String, Object> afterSlots, JsonNode changes, java.util.Set<String> asked,
                                  boolean edit) {
        Map<String, JsonNode> before = said(mapper, beforeSlots);
        Map<String, JsonNode> after = said(mapper, afterSlots);
        for (String slot : asked) {
            boolean changed = !java.util.Objects.equals(before.get(slot), after.get(slot));
            boolean listed = false;
            for (JsonNode c : changes) {
                listed |= slot.equals(c.path("slot").asText());
            }
            if (edit ? changed || listed : changed && after.get(slot) != null) {
                return "asked slot already changed slot=" + slot.replaceAll("[^A-Za-z0-9_]", "?");
            }
        }
        return null;
    }

    /** 틀린 곳이 있으면 이유(칸 이름만, 값은 적지 않음), 맞으면 null */
    static String mismatch(ObjectMapper mapper, Map<String, Object> beforeSlots, Map<String, Object> afterSlots,
                           JsonNode changes) {
        Map<String, JsonNode> before = said(mapper, beforeSlots);
        Map<String, JsonNode> after = said(mapper, afterSlots);
        Map<String, List<JsonNode>> bySlot = new TreeMap<>();
        for (JsonNode c : changes) {
            bySlot.computeIfAbsent(c.path("slot").asText(), k -> new ArrayList<>()).add(c);
        }
        java.util.Set<String> slots = new java.util.TreeSet<>(before.keySet());
        slots.addAll(after.keySet());
        slots.addAll(bySlot.keySet());
        for (String slot : slots) {
            JsonNode b = before.get(slot);
            JsonNode a = after.get(slot);
            List<JsonNode> cs = bySlot.getOrDefault(slot, List.of());
            boolean list = (b != null && b.isArray()) || (a != null && a.isArray());
            if (!(list ? listMatches(b, a, cs) : singleMatches(b, a, cs))) {
                // AI가 준 칸 이름이라 로그에 이상한 글자가 안 들어가게 거름
                return "changes do not match goal slot=" + slot.replaceAll("[^A-Za-z0-9_]", "?");
            }
        }
        return null;
    }

    /** 한 값 칸: 변경은 하나만. 없던 칸 add · 값 바뀜 set(before 포함) · 없어짐 remove. 안 바뀌었으면 변경도 없어야 함 */
    private static boolean singleMatches(JsonNode b, JsonNode a, List<JsonNode> cs) {
        if (java.util.Objects.equals(b, a)) {
            return cs.isEmpty();
        }
        if (cs.size() != 1) {
            return false;
        }
        JsonNode c = cs.get(0);
        String op = b == null ? "add" : a == null ? "remove" : "set";
        return op.equals(c.path("op").asText())
                && (a == null || a.equals(c.get("value")))
                && (b == null || b.equals(c.get("before")));
    }

    /**
     * 목록 칸: 항목마다 add(value) · remove(before). 같은 항목이 여러 개여도 개수까지 같아야 함. 목록 통째 set은 안 됨.
     * S5와 다른 점 하나: AI-02는 하나일 때 글자(「짜장면」), 더하면 목록으로 보내서(시나리오 v0.5) 한 값은 항목 하나짜리 목록으로 본다.
     * 막으면 「탕수육도 추가해 줘」가 실패함. 값 대조는 그대로라 어긋난 값은 여전히 걸림. 계약 문구는 12/24에 맞춤
     */
    private static boolean listMatches(JsonNode b, JsonNode a, List<JsonNode> cs) {
        List<JsonNode> added = minus(a, b);
        List<JsonNode> removed = minus(b, a);
        for (JsonNode c : cs) {
            boolean ok = switch (c.path("op").asText()) {
                case "add" -> added.remove(c.get("value"));
                case "remove" -> removed.remove(c.get("before"));
                default -> false;
            };
            if (!ok) {
                return false;
            }
        }
        return added.isEmpty() && removed.isEmpty();
    }

    private static List<JsonNode> minus(JsonNode from, JsonNode other) {
        List<JsonNode> left = new ArrayList<>();
        items(from).forEach(left::add);
        items(other).forEach(left::remove);
        return left;
    }

    private static Iterable<JsonNode> items(JsonNode v) {
        return v == null ? List.of() : v.isArray() ? v : List.of(v);
    }

    /** 말한 값만(칸 없음과 null은 같은 뜻, C2 0.6.0). */
    private static Map<String, JsonNode> said(ObjectMapper mapper, Map<String, Object> slots) {
        Map<String, JsonNode> out = new TreeMap<>();
        slots.forEach((k, v) -> {
            if (v != null) {
                out.put(k, mapper.valueToTree(v));
            }
        });
        return out;
    }
}
