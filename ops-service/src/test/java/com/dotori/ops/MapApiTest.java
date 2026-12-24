package com.dotori.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties="server.address=127.0.0.1")
@AutoConfigureMockMvc
class MapApiTest {
    private static final String URL="/v1/maps/com.korail.talk";
    private static final Path ROOT=Path.of(System.getProperty("dotori.root"));
    private static final EmbeddedPostgres PG=postgres();

    static EmbeddedPostgres postgres() {
        try {
            var pg=EmbeddedPostgres.builder().start();
            try (var c=pg.getPostgresDatabase().getConnection(); var st=c.createStatement()) {
                st.execute("CREATE ROLE dotori_guide; CREATE ROLE dotori_ops LOGIN; CREATE SCHEMA ops AUTHORIZATION dotori_ops; SET ROLE dotori_ops;");
                st.execute(Files.readString(ROOT.resolve("dev/spring/c3-ops.sql")));
            }
            return pg;
        } catch(Exception ex) {throw new IllegalStateException(ex);}
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->PG.getJdbcUrl("dotori_ops","postgres"));
        r.add("spring.datasource.username",()->"dotori_ops");
        r.add("OPS_JWT_PUBLIC_KEY",TestTokens::publicKeyBase64);
    }

    @AfterAll static void close() throws IOException {PG.close();}

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper mapper;
    private ObjectNode fixture;
    private final String jwt=TestTokens.token("synthetic");

    @BeforeEach void prepare() throws IOException {
        fixture=(ObjectNode)mapper.readTree(ROOT.resolve("contracts/examples/korail-map/ok01-korail-map.json").toFile());
        db.execute("TRUNCATE ops.application,ops.app_category,ops.map_release");
        db.execute("INSERT INTO ops.application(package,name) VALUES ('com.korail.talk','시험'),('org.empty','빈 지도')");
        db.execute("INSERT INTO ops.app_category(package,category,support) VALUES ('com.korail.talk','TRAVEL_AND_LOCAL','SUPPORTED'),('org.empty','FOOD_AND_DRINK','LEARNING')");
        save(4);
    }

    void save(int number) {
        fixture.put("map_version",number);
        db.update("INSERT INTO ops.map_release(package,map_version,body,released_at) VALUES('com.korail.talk',?,?::jsonb,now())",number,fixture.toString());
    }

    MockHttpServletResponse request(String path,String token,String tag,int code) throws Exception {
        var q=get(path);
        if(token!=null) q.header("Authorization","Bearer "+token);
        if(tag!=null) q.header("If-None-Match",tag);
        var r=mvc.perform(q).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(code);
        assertThat(r.getHeader("X-Trace-Id")).isNotBlank();
        if(code>=400) assertThat(mapper.readTree(r.getContentAsByteArray()).path("traceId"))
                .isEqualTo(mapper.getNodeFactory().textNode(r.getHeader("X-Trace-Id")));
        return r;
    }

    private void assertErrorBody(MockHttpServletResponse response, String code) throws IOException {
        var error = mapper.readTree(response.getContentAsByteArray()).path("error");
        assertThat(error.path("code")).as("error.code").isEqualTo(mapper.getNodeFactory().textNode(code));
        var message = error.path("message");
        assertThat(message.isTextual()).as("error.message is a string").isTrue();
        assertThat(message.asText()).as("error.message").isNotBlank();
    }

    @Test void listAndRead() throws Exception {
        var rows=mapper.readTree(request("/v1/maps",jwt,null,200).getContentAsByteArray()).path("apps");
        assertThat(rows.size()).isEqualTo(2);
        assertThat(rows.get(0).path("map_version").asInt()).isEqualTo(4);
        assertThat(rows.get(1).path("map_version").isNull()).isTrue();
        var first=request(URL,jwt,null,200);
        assertThat(first.getHeader("ETag")).isEqualTo("\"com.korail.talk-v4-any\"");
        assertThat(mapper.readTree(first.getContentAsByteArray())).isEqualTo(fixture);
        assertErrorBody(request("/v1/maps/org.empty",jwt,null,404), "MAP_NOT_FOUND");
        assertErrorBody(request("/v1/maps/org.absent",jwt,null,404), "MAP_NOT_FOUND");
    }

    @Test void versionedDownloadMatchesIndex() throws Exception {
        var apps = mapper.readTree(request("/v1/maps", jwt, null, 200).getContentAsByteArray()).path("apps");
        var download = request(URL + "?appVersion=7.1.5", jwt, null, 200);
        var map = mapper.readTree(download.getContentAsByteArray());

        assertThat(map.path("package")).isEqualTo(fixture.path("package"));
        assertThat(map.path("map_version")).isEqualTo(fixture.path("map_version"));
        assertThat(apps).filteredOn(app -> app.path("package").equals(map.path("package")))
                .singleElement().satisfies(app -> {
                    assertThat(app.path("map_version")).as("index map_version").isEqualTo(map.path("map_version"));
                    assertThat(app.path("app_version_range")).isEqualTo(map.path("app_version_range"));
                });
        assertThat(download.getHeader("ETag")).isEqualTo("\"com.korail.talk-v4-7.1.5\"");
    }

    @Test void conditionalReadTwentyTimesAndUpgrade() throws Exception {
        String path=URL+"?appVersion=7.1.4";
        String tag=request(path,jwt,null,200).getHeader("ETag");
        assertThat(tag).isEqualTo("\"com.korail.talk-v4-7.1.4\"");
        for(int i=0;i<20;i++) {
            var response=request(path,jwt,tag,304);
            assertThat(response.getContentAsByteArray()).isEmpty();
            assertThat(response.getHeader("ETag")).isEqualTo(tag);
        }
        request(path,jwt,"W/"+tag,304);
        request(URL+"?appVersion=7.1.5",jwt,tag,200);
        save(5);
        assertThat(request(path,jwt,tag,200).getHeader("ETag")).contains("-v5-");
        db.update("UPDATE ops.application SET enabled=false");
        request(path,jwt,"*",404);
    }

    @Test void deriveSupportFromPublishedRevision() throws Exception {
        db.update("UPDATE ops.app_category SET support='LEARNING'");
        assertThat(db.queryForObject("SELECT support FROM ops.app_support WHERE package='com.korail.talk'",String.class)).isEqualTo("SUPPORTED");
        request(URL,jwt,null,200);
        var apps=mapper.readTree(request("/v1/maps",jwt,null,200).getContentAsByteArray()).path("apps");
        assertThat(apps.get(0).path("map_version").asInt()).isEqualTo(4);
    }

    @Test void unpublishedAppHasNullRange() throws Exception {
        var row=mapper.readTree(request("/v1/maps",jwt,null,200).getContentAsByteArray()).path("apps").get(1);
        assertThat(row.path("app_version_range").isNull()).isTrue();
        assertThat(row.path("map_version").isNull()).isTrue();
        assertThat(row.path("name").asText()).isEqualTo("빈 지도");
    }

    @Test void compareNumericPrefixButTagOriginalVersion() throws Exception {
        var tag=request(URL+"?appVersion=7.1.4-beta",jwt,null,200).getHeader("ETag");
        assertThat(tag).endsWith("7.1.4-beta"+(char)34);
        request(URL+"?appVersion=7.1.4",jwt,tag,200);
        request(URL+"?appVersion=7..1",jwt,null,404);
        request(URL+"?appVersion=6.1-beta",jwt,null,404);
    }

    @Test void enforcePackageLength() throws Exception {
        request("/v1/maps/"+"a".repeat(200),jwt,null,404);
        request("/v1/maps/"+"a".repeat(201),jwt,null,400);
    }

    @Test void authenticationBeforeCache() throws Exception {
        var invalid = TestTokens.sign("fake", TestTokens.generate(), Instant.now().plusSeconds(600));
        var expired = TestTokens.sign("expired", TestTokens.KEYS, Instant.now().minusSeconds(600));
        assertErrorBody(request("/v1/maps",null,null,401), "AUTH_EXPIRED");
        assertErrorBody(request(URL,null,"*",401), "AUTH_EXPIRED");
        assertErrorBody(request(URL,invalid,null,401), "AUTH_EXPIRED");
        assertErrorBody(request(URL,expired,null,401), "AUTH_EXPIRED");
    }

    @Test void requiredStepAndInvalidVersions() throws Exception {
        request(URL+"?appVersion=6.2",jwt,null,404);
        request(URL+"?appVersion=7&appVersion=8",jwt,null,400);
        request(URL+"?appVersion=beta",jwt,null,404);
        for(var s:fixture.path("screens")) if("K1_MAIN".equals(s.path("key").asText()))
            ((ObjectNode)s).putObject("valid").put("from","7.0");
        save(5);
        request(URL+"?appVersion=6.9",jwt,null,404);
        request(URL+"?appVersion=7.0",jwt,null,200);
    }

    private ObjectNode searchEdge() {
        ObjectNode search = null;
        for (var edge : fixture.withArray("edges")) {
            if ("e08-search".equals(edge.path("id").asText())) search = (ObjectNode)edge;
        }
        assertThat(search).isNotNull();
        return search;
    }

    @Test void staleLinkIsNotARoute() throws Exception {
        searchEdge().put("status","STALE");
        save(5);
        request(URL+"?appVersion=7.1.5",jwt,"*",404);
    }

    @Test void otherFeatureIsNotARoute() throws Exception {
        var other = fixture.withArray("features").get(0).deepCopy();
        ((ObjectNode)other).put("key", "other");
        fixture.withArray("features").add(other);
        searchEdge().put("feature","other");
        save(5);
        request(URL,jwt,null,404);
    }

    @Test void versionMustRetainSearch() throws Exception {
        searchEdge().putObject("valid").put("from","7.1.6");
        save(5);
        request(URL+"?appVersion=7.1.5",jwt,null,404);
        request(URL+"?appVersion=7.1.6",jwt,null,200);
    }

    @Test void candidateIsNotPublished() throws Exception {
        searchEdge().put("status","CANDIDATE");
        save(5);
        request(URL,jwt,null,404);
    }

    @Test void blockedAppHiddenFromBothReads() throws Exception {
        db.update("UPDATE ops.app_category SET support='BLOCKED',reason='test' WHERE package='com.korail.talk'");
        request(URL,jwt,"*",404);
        var apps=mapper.readTree(request("/v1/maps",jwt,null,200).getContentAsByteArray()).path("apps");
        assertThat(apps.size()).isEqualTo(1);
    }

    @Test void disabledReleaseIsUnavailableEvenWithCachedTag() throws Exception {
        String etag=request(URL,jwt,null,200).getHeader("ETag");
        db.update("UPDATE ops.application SET enabled=false WHERE package='com.korail.talk'");
        request(URL,jwt,etag,404);
        var apps=mapper.readTree(request("/v1/maps",jwt,null,200).getContentAsByteArray()).path("apps");
        assertThat(apps.size()).isEqualTo(1);
        assertThat(apps.get(0).path("package").asText()).isEqualTo("org.empty");
    }

    @Test void dbFailureRetainsTraceAndRetry() throws Exception {
        db.execute("ALTER TABLE ops.map_release RENAME TO unavailable");
        try {
            var failure=request(URL,jwt,null,503);
            assertThat(failure.getHeader("Retry-After")).isEqualTo("10");
            assertThat(mapper.readTree(failure.getContentAsByteArray()).path("error").path("code").asText()).isEqualTo("SERVER_BUSY");
        } finally {
            db.execute("ALTER TABLE ops.unavailable RENAME TO map_release");
        }
    }

    @Test void encodedTags() {
        assertThat(MapProjection.tag("pkg",1,"any")).isEqualTo("\"pkg-v1-%61ny\"");
        assertThat(MapProjection.tag("pkg",1,"7.1.4 \"beta\"%")).endsWith("7.1.4%20%22beta%22%25\"");
    }

    @org.springframework.boot.test.web.server.LocalServerPort
    int port;

    @Test void loopbackDownloadAndCache() throws Exception {
        var client=java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(4)).build();
        String base="http://127.0.0.1:"+port;
        var getMap=java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+URL))
                .timeout(java.time.Duration.ofSeconds(5));
        var bytes=java.net.http.HttpResponse.BodyHandlers.ofByteArray();
        var unauth=client.send(getMap.GET().build(),bytes);
        assertThat(unauth.statusCode()).isEqualTo(401);
        var index=client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/v1/maps"))
                .timeout(java.time.Duration.ofSeconds(5)).header("Authorization","Bearer "+jwt).GET().build(),bytes);
        assertThat(index.statusCode()).isEqualTo(200);
        var data=client.send(getMap.header("Authorization","Bearer "+jwt).GET().build(),bytes);
        assertThat(data.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(data.body())).isEqualTo(fixture);
        assertThat(mapper.readTree(index.body()).path("apps").get(0).path("map_version"))
                .isEqualTo(fixture.path("map_version"));
        var tag=data.headers().firstValue("ETag").orElseThrow();
        var cached=getMap.header("If-None-Match",tag).GET().build();
        var trace=new java.util.HashSet<String>();
        for(int i=0;i<20;i++){
            var hit=client.send(cached,bytes);
            assertThat(hit.statusCode()).isEqualTo(304);
            assertThat(hit.body()).isEmpty();
            assertThat(trace.add(hit.headers().firstValue("X-Trace-Id").orElseThrow())).isTrue();
        }
    }
}
