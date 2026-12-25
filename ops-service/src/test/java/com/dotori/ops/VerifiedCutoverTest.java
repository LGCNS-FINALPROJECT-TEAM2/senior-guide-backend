package com.dotori.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "dotori.maps.verified-only=true")
@AutoConfigureMockMvc
class VerifiedCutoverTest {
    private static final String PACKAGE = "org.example.rail";
    private static final String URL = "/v1/maps/" + PACKAGE;
    private static final String CATEGORY = "TRAVEL_AND_LOCAL";
    private static final Path ROOT = Path.of(System.getProperty("dotori.root"));
    private static final EmbeddedPostgres PG = postgres();
    private static final JdbcTemplate OWNER = new JdbcTemplate(PG.getDatabase("dotori_ops", "postgres"));

    private final String jwt = TestTokens.token("synthetic-verified-read");
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;

    private static EmbeddedPostgres postgres() {
        try {
            var pg = EmbeddedPostgres.builder().start();
            try (var connection = pg.getPostgresDatabase().getConnection();
                 var statement = connection.createStatement()) {
                statement.execute("""
                    CREATE ROLE dotori_guide;
                    CREATE ROLE dotori_ops LOGIN;
                    CREATE ROLE dotori_ops_reader LOGIN;
                    CREATE SCHEMA ops AUTHORIZATION dotori_ops;
                    SET ROLE dotori_ops;
                    """);
                String schema = Files.readString(ROOT.resolve("dev/spring/c3-ops.sql"));
                // These synthetic fixtures model the release table after the separate format migration.
                String oldConstraint = "body->>'schema_version'='c3/0.4.0'";
                assertThat(schema).contains(oldConstraint);
                statement.execute(schema.replace(oldConstraint,
                        "body->>'schema_version' IN ('c3/0.4.0','c3/0.5.0')"));
                statement.execute("""
                    GRANT USAGE ON SCHEMA ops TO dotori_ops_reader;
                    GRANT SELECT ON ops.application, ops.app_category, ops.map_release TO dotori_ops_reader;
                    """);
                statement.execute(Files.readString(ROOT.resolve("dev/spring/verified.sql")));
            } catch (Exception | AssertionError e) {
                pg.close();
                throw e;
            }
            return pg;
        } catch (Exception e) {
            throw new IllegalStateException("could not initialize the isolated map database", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> PG.getJdbcUrl("dotori_ops_reader", "postgres"));
        registry.add("spring.datasource.username", () -> "dotori_ops_reader");
        registry.add("OPS_JWT_PUBLIC_KEY", TestTokens::publicKeyBase64);
    }

    @AfterAll
    static void close() throws IOException {
        PG.close();
    }

    @BeforeEach
    void prepare() {
        OWNER.execute("TRUNCATE ops.map_release_approval, ops.map_release, ops.app_category, ops.application");
        OWNER.update("INSERT INTO ops.application(package, name) VALUES (?, '시험용 철도')", PACKAGE);
        OWNER.update("INSERT INTO ops.app_category(package, category, support) VALUES (?, ?, 'SUPPORTED')",
                PACKAGE, CATEGORY);
    }

    @Test
    void versionlessReadUsesLatestApprovedRevisionAndAnyEtag() throws Exception {
        release(3, "c3/0.5.0", "7.1.5", "7.1.7", CATEGORY);
        approve(3);
        release(4, "c3/0.5.0", "7.1.5", "7.1.7", CATEGORY);

        assertThat(listed().path("map_version").asInt()).isEqualTo(3);
        var response = request(URL, null, 200);
        assertThat(body(response).path("map_version").asInt()).isEqualTo(3);
        assertThat(response.getHeader("ETag")).isEqualTo(tag(3, "any"));
        assertThat(request(URL, tag(3, "any"), 304).getContentAsByteArray()).isEmpty();
        request(URL + "?appVersion=7.1.5", tag(3, "any"), 200);
    }

    @Test
    void indexShowsLatestApprovedWhileFileChoosesTheHighestCompatibleRange() throws Exception {
        release(3, "c3/0.5.0", "7.1.4", "7.1.6", CATEGORY);
        approve(3);
        release(4, "c3/0.5.0", "7.1.6", "7.1.7", CATEGORY);
        approve(4);
        release(5, "c3/0.5.0", "7.1.4", "7.1.9", CATEGORY);

        var index = listed();
        assertThat(index.path("map_version").asInt()).isEqualTo(4);
        for (String version : new String[]{"7.1.4", "7.1.5"}) {
            var older = request(URL + "?appVersion=" + version, null, 200);
            assertThat(body(older).path("map_version").asInt()).isEqualTo(3);
            assertThat(older.getHeader("ETag")).isEqualTo(tag(3, version));
            request(URL + "?appVersion=" + version, tag(3, version), 304);
        }
        for (String version : new String[]{"7.1.6", "7.1.7"}) {
            var newer = body(request(URL + "?appVersion=" + version, null, 200));
            assertThat(newer.path("map_version").asInt()).isEqualTo(4);
            assertThat(newer.path("app_version_range")).isEqualTo(index.path("app_version_range"));
        }
        request(URL + "?appVersion=7.1.3", tag(3, "7.1.4"), 404);
        request(URL + "?appVersion=7.1.8", tag(4, "7.1.7"), 404);
    }

    @Test
    void revocationBlocksCachedVersionEvenWhenIndexDoesNotChange() throws Exception {
        release(3, "c3/0.5.0", "7.1.5", "7.1.5", CATEGORY);
        approve(3);
        release(4, "c3/0.5.0", "7.1.6", "7.1.6", CATEGORY);
        approve(4);

        request(URL + "?appVersion=7.1.5", tag(3, "7.1.5"), 304);
        revoke(3);
        assertThat(listed().path("map_version").asInt()).isEqualTo(4);
        assertThat(body(request(URL + "?appVersion=7.1.5", tag(3, "7.1.5"), 404))
                .path("error").path("code").asText()).isEqualTo("MAP_NOT_FOUND");
        assertThat(OWNER.queryForObject("SELECT count(*) FROM ops.map_release", Integer.class)).isEqualTo(2);
    }

    @Test
    void revokedLatestReturnsAnOlderEligibleBodyThen404WhenNoneRemain() throws Exception {
        for (int version : new int[]{3, 4}) {
            release(version, "c3/0.5.0", "7.1.5", "7.1.5", CATEGORY);
            approve(version);
        }
        String path = URL + "?appVersion=7.1.5";
        request(path, tag(4, "7.1.5"), 304);
        revoke(4);
        assertThat(request(path, tag(4, "7.1.5"), 200).getHeader("ETag")).isEqualTo(tag(3, "7.1.5"));
        assertThat(listed().path("map_version").asInt()).isEqualTo(3);
        revoke(3);
        request(path, tag(3, "7.1.5"), 404);
        request(URL, tag(4, "any"), 404);
        request(URL, "*", 404);
        assertThat(listed().path("map_version").isNull()).isTrue();
    }

    @Test
    void approvalsCannotExposeLegacyOrUnboundedMaps() throws Exception {
        release(1, "c3/0.4.0", "7.1.5", "7.1.6", CATEGORY);
        approve(1);
        release(2, "c3/0.5.0", "7.1.5", null, CATEGORY);
        approve(2);

        assertThat(listed().path("map_version").isNull()).isTrue();
        request(URL, tag(1, "any"), 404);
        request(URL + "?appVersion=7.1.6", tag(2, "7.1.6"), 404);
    }

    @Test
    void optInSupportsUnclassifiedAppsAndValidatesVersionInput() throws Exception {
        OWNER.update("UPDATE ops.app_category SET category=NULL WHERE package=?", PACKAGE);
        release(3, "c3/0.5.0", "7.1.5", "7.1.6", null);
        approve(3);
        assertThat(listed().path("category").isNull()).isTrue();
        assertThat(listed().path("map_version").asInt()).isEqualTo(3);
        assertThat(body(request(URL, null, 200)).path("category").isNull()).isTrue();
        assertThat(request(URL + "?appVersion=7.1.5-beta", null, 200).getHeader("ETag"))
                .isEqualTo(tag(3, "7.1.5-beta"));
        request(URL + "?appVersion=", null, 400);
        request(URL + "?appVersion=7.1.5&appVersion=7.1.6", null, 400);
        request(URL + "?appVersion=7-" + "x".repeat(99), null, 400);
        mvc.perform(get(URL).header("If-None-Match", tag(3, "any")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void onlyTheReadViewIsGrantedToTheReader() {
        Boolean restricted = OWNER.queryForObject("""
                SELECT has_table_privilege('dotori_ops_reader', 'ops.verified_map_release', 'SELECT')
                   AND NOT has_table_privilege('dotori_ops_reader', 'ops.verified_map_release', 'INSERT,UPDATE,DELETE')
                   AND NOT has_table_privilege('dotori_ops_reader', 'ops.map_release_approval', 'SELECT,INSERT,UPDATE,DELETE')
                   AND NOT has_table_privilege('dotori_guide', 'ops.verified_map_release', 'SELECT')
                """, Boolean.class);
        assertThat(restricted).isTrue();
    }

    private void release(int rev, String schema, String from, String to, String category) {
        var map = mapper.createObjectNode();
        map.put("package", PACKAGE).put("schema_version", schema).put("map_version", rev)
                .put("category", category).put("published_at", "2026-12-01T00:00:00Z");
        map.putObject("app_version_range").put("from", from).put("to", to);
        map.putObject("match_defaults").put("min_overlap", 0.5).put("min_margin", 0.2);
        var screens = map.putArray("screens");
        for (String key : new String[]{"HOME", "FINISH"}) {
            screens.addObject().put("key", key).put("name", key).put("risk", "NONE")
                    .putObject("match").putArray("required_text").add(key);
        }
        var feature = map.putArray("features").addObject().put("key", "example").put("name", "시험용 경로");
        feature.putArray("route").add("HOME").add("FINISH");
        feature.putObject("done").put("screen", "FINISH").put("after", "HOME");
        map.putArray("edges").addObject().put("id", "go").put("from", "HOME").put("to", "FINISH")
                .put("action", "TAP").put("status", "ACTIVE").put("source", "manual")
                .put("say", "다음으로 이동하세요.").put("help", "시험용 안내입니다.")
                .putObject("selector").put("role", "BUTTON").put("text", "다음").put("pick", "only");
        OWNER.update("INSERT INTO ops.map_release(package, map_version, body) VALUES (?, ?, ?::jsonb)",
                PACKAGE, rev, map.toString());
    }

    private void approve(int rev) {
        OWNER.update("INSERT INTO ops.map_release_approval(package, map_version) VALUES (?, ?)", PACKAGE, rev);
    }

    private void revoke(int rev) {
        assertThat(OWNER.update("UPDATE ops.map_release_approval SET revoked_at=now() WHERE package=? AND map_version=?",
                PACKAGE, rev)).isEqualTo(1);
    }

    private MockHttpServletResponse request(String path, String etag, int expected) throws Exception {
        var request = get(path).header("Authorization", "Bearer " + jwt);
        if (etag != null) request.header("If-None-Match", etag);
        return mvc.perform(request).andExpect(status().is(expected))
                .andExpect(header().exists("X-Trace-Id")).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws IOException {
        return mapper.readTree(response.getContentAsByteArray());
    }

    private JsonNode listed() throws Exception {
        var apps = body(request("/v1/maps", null, 200)).path("apps");
        assertThat(apps.size()).as("registered app in the index").isEqualTo(1);
        return apps.get(0);
    }

    private String tag(int revision, String version) {
        return "\"" + PACKAGE + "-v" + revision + "-" + version + "\"";
    }
}
