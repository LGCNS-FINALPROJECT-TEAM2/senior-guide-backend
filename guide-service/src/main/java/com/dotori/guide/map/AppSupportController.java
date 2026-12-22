package com.dotori.guide.map;

import com.dotori.guide.api.TraceIdFilter;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Read the support decision view. Unknown packages must not cause writes. */
@RestController
class AppSupportController {
    private final JdbcTemplate db;

    AppSupportController(JdbcTemplate db) { this.db = db; }

    @GetMapping("/v1/apps/{pkg}")
    ResponseEntity<?> support(@PathVariable String pkg) {
        if (pkg.length() > 255 || !pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*")) {
            return ResponseEntity.badRequest().body(Map.of("traceId", TraceIdFilter.current(),
                    "error", Map.of("code","BAD_REQUEST","message","Invalid package")));
        }
        var result = db.queryForList("SELECT package, category, support, reason FROM ops.app_support WHERE package = ?", pkg);
        if (!result.isEmpty()) return ResponseEntity.ok(result.getFirst());
        Map<String,Object> unknown = new java.util.LinkedHashMap<>();
        unknown.put("package", pkg);
        unknown.put("category", null);
        unknown.put("support", "LEARNING");
        return ResponseEntity.ok(unknown);
    }
}
