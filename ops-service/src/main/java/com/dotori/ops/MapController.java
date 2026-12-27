package com.dotori.ops;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/** C3 public reads only. No publication endpoint. */
@RestController
class MapController {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final boolean verifiedOnly;

    MapController(JdbcTemplate db, ObjectMapper json,
                  @Value("${dotori.maps.verified-only:false}") boolean verifiedOnly) {
        this.db = db;
        this.json = json;
        this.verifiedOnly = verifiedOnly;
    }

    /** These are fixed identifiers. Request values are bound separately. */
    private String releaseSource() {
        return verifiedOnly ? "ops.verified_map_release" : "ops.map_release";
    }

    @GetMapping("/v1/maps")
    ResponseEntity<?> list() {
        var rows=db.queryForList("""
            SELECT a.package, a.name, c.category, m.map_version, m.body->>'app_version_range' AS app_version_range
            FROM ops.application a JOIN ops.app_category c USING(package)
            LEFT JOIN LATERAL (
              SELECT map_version, body FROM %s r
              WHERE r.package=a.package ORDER BY map_version DESC LIMIT 1
            ) m ON true
            WHERE a.enabled AND c.support IN ('SUPPORTED','LEARNING') %s
            ORDER BY a.package
            """.formatted(releaseSource(), verifiedOnly ? "" : "AND c.category IS NOT NULL"));
        for (var row:rows) {
            String range=(String)row.get("app_version_range");
            if (range!=null) row.put("app_version_range",parse(range));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("apps",rows));
    }

    @GetMapping("/v1/maps/{pkg}")
    ResponseEntity<?> read(@PathVariable String pkg, HttpServletRequest req, HttpServletResponse res) {
        String[] versions=req.getParameterValues("appVersion");
        int maxVersionLength = verifiedOnly ? 100 : 120;
        if (pkg.length()>200 || !pkg.matches("[A-Za-z][A-Za-z0-9_.]*")
                || (versions!=null && (versions.length!=1 || versions[0].isBlank() || versions[0].length()>maxVersionLength))) {
            return error(res,400,"BAD_REQUEST");
        }
        String raw=versions==null ? null : versions[0];
        // Only compare a numeric prefix. Keep the unmodified version in the ETag.
        if (raw!=null && !MapProjection.versionName(raw)) return error(res,404,"MAP_NOT_FOUND");
        var maps = db.queryForList("""
            SELECT m.map_version, m.body::text AS payload, c.category
            FROM %s m JOIN ops.application a USING(package) JOIN ops.app_category c USING(package)
            WHERE a.enabled AND c.support IN ('SUPPORTED','LEARNING') AND m.package=?
            ORDER BY m.map_version DESC %s
            """.formatted(releaseSource(), verifiedOnly ? "" : "LIMIT 1"), pkg);
        for (var row : maps) {
            int rev = (int) row.get("map_version");
            ObjectNode map = parse((String) row.get("payload"));
            if (!pkg.equals(map.path("package").asText()) || rev != map.path("map_version").asInt()
                    || !matchesCategory(map, row.get("category"))) {
                return error(res, 500, "SERVER_ERROR");
            }
            if (!MapProjection.keepRoute(map, raw)) continue;
            // An ETag can revalidate only the eligible release selected for this request.
            return ResponseEntity.ok().cacheControl(CacheControl.noCache().cachePrivate())
                    .eTag(MapProjection.tag(pkg, rev, raw)).body(map);
        }
        return error(res, 404, "MAP_NOT_FOUND");
    }

    private boolean matchesCategory(ObjectNode map, Object category) {
        var value = map.path("category");
        if (!verifiedOnly) return value.asText().equals(category);
        return category == null ? value.isNull() : category.equals(value.textValue());
    }

    private ObjectNode parse(String data) {
        try { return json.readValue(data,ObjectNode.class); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("invalid published document"); }
    }

    @ExceptionHandler({DataAccessException.class,IllegalStateException.class,IllegalArgumentException.class})
    ResponseEntity<?> unavailable(HttpServletResponse res) { res.setHeader("Retry-After","10"); return error(res,503,"SERVER_BUSY"); }

    private ResponseEntity<?> error(HttpServletResponse res,int status,String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of(
                "traceId",res.getHeader("X-Trace-Id"),"error",Map.of("code",code,"message",code)));
    }
}
