package com.dotori.account;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

/** 시험용 PostgreSQL 17. 진짜 DB처럼 안내 서비스 역할(dotori_guide)이 먼저 있어야 V4의 GRANT가 지나간다. */
public final class TestDb {

    private TestDb() {
    }

    public static EmbeddedPostgres start() {
        try {
            EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
            try (var c = pg.getPostgresDatabase().getConnection(); var s = c.createStatement()) {
                s.execute("CREATE ROLE dotori_guide LOGIN");
            }
            return pg;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
