package com.dotori.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Fail closed when an app update removes a required step. */
final class MapProjection {
    private MapProjection() {}

    private static final java.util.regex.Pattern VERSION = java.util.regex.Pattern.compile(
            "([0-9]{1,9}(?:\\.[0-9]{1,9}){0,7})(?:[^0-9.\\p{Cntrl}]\\P{Cntrl}*)?");

    static boolean versionName(String raw) {
        return raw != null && VERSION.matcher(raw).matches();
    }

    private static int[] version(String raw) {
        var match=VERSION.matcher(raw);
        if (!match.matches()) throw new IllegalArgumentException("non-numeric bounds");
        return Arrays.copyOf(Arrays.stream(match.group(1).split("\\.")).mapToInt(Integer::parseInt).toArray(), 8);
    }

    private static boolean fits(JsonNode range, int[] current) {
        return Arrays.compare(current, version(range.path("from").asText())) >= 0
            && (!range.hasNonNull("to") || Arrays.compare(current, version(range.path("to").asText())) <= 0);
    }

    static boolean keepRoute(ObjectNode map, String appVersion) {
        int[] current = appVersion == null ? null : version(appVersion);
        if (current != null && !fits(map.path("app_version_range"), current)) return false;
        Set<String> keep = new HashSet<>();
        Set<String> stopped = new HashSet<>();
        var screens = map.withArray("screens");
        for (int i = screens.size()-1; i >= 0; i--) {
            JsonNode screen = screens.get(i);
            if (current != null && screen.has("valid") && !fits(screen.get("valid"), current)) {
                screens.remove(i);
                continue;
            }
            String key = screen.path("key").asText();
            keep.add(key);
            if (screen.path("risk").asText().equals("STOP")) stopped.add(key);
        }
        var edges = map.withArray("edges");
        for (int i = edges.size()-1; i >= 0; i--) {
            JsonNode edge = edges.get(i);
            if (!Set.of("ACTIVE", "STALE").contains(edge.path("status").asText())) return false;
            if (!keep.contains(edge.path("from").asText()) || !keep.contains(edge.path("to").asText())
                    || (current != null && edge.has("valid") && !fits(edge.get("valid"), current))) {
                edges.remove(i);
            }
        }
        // Never use an obsolete edge or another task's edge to prove a route works.
        for (JsonNode feature : map.path("features")) {
            String task = feature.path("key").asText();
            Map<String, Set<String>> next = new HashMap<>();
            for (JsonNode edge : edges) {
                String from = edge.path("from").asText();
                if ("ACTIVE".equals(edge.path("status").asText()) && !stopped.contains(from)
                        && (!edge.has("feature") || task.equals(edge.get("feature").asText()))) {
                    next.computeIfAbsent(from, unused -> new HashSet<>()).add(edge.path("to").asText());
                }
            }
            JsonNode end = feature.path("done");
            if (!keep.contains(end.path("screen").asText()) ||
                    (end.hasNonNull("after") && !keep.contains(end.path("after").asText()))) return false;
            List<String> route = new ArrayList<>();
            feature.path("route").forEach(k -> route.add(k.asText()));
            if (route.isEmpty() || !keep.containsAll(route)) return false;
            for (int i=1; i<route.size(); i++) {
                String target = route.get(i);
                Set<String> later = new HashSet<>(route.subList(i+1, route.size()));
                later.remove(target);
                if (!canReach(route.get(i-1), target, next, later)) return false;
            }
        }
        return !keep.isEmpty() && !map.path("features").isEmpty();
    }

    private static boolean canReach(String src, String dst, Map<String,Set<String>> next, Set<String> later) {
        Set<String> seen = new HashSet<>();
        var todo = new ArrayDeque<String>();
        todo.add(src);
        while (!todo.isEmpty()) {
            String key = todo.remove();
            if (key.equals(dst)) return true;
            if (!seen.add(key)) continue;
            for (String step : next.getOrDefault(key, Set.of())) {
                if (!later.contains(step)) todo.add(step);
            }
        }
        return false;
    }

    static String tag(String pkg, int rev, String raw) {
        StringBuilder result = new StringBuilder("\"").append(pkg).append("-v").append(rev).append("-");
        if (raw == null) result.append("any");
        else if ("any".equals(raw)) result.append("%61ny");
        else for (byte b : raw.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 255;
            if ((c>='0' && c<='9') || (c>='A' && c<='Z') || (c>='a' && c<='z') || "-._~".indexOf(c)>=0) {
                result.append((char)c);
            } else result.append(String.format("%%%02X",c));
        }
        return result.append('"').toString();
    }
}
