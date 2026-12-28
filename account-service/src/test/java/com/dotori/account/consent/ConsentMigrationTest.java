package com.dotori.account.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dotori.account.TestDb;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * V4가 새 DB와 「시험용 동의 표가 먼저 있는 DB」(홈서버) 둘 다에서 되는지. 진짜처럼 dotori_account 역할로 이행한다.
 */
class ConsentMigrationTest {

    /** 옛 dev/spring/seed-dev-consent.sh가 만들던 것. */
    static final String OLD_SEED = """
            CREATE TABLE account.consent (
                id           BIGSERIAL PRIMARY KEY,
                account_id   VARCHAR(64) NOT NULL,
                kind         VARCHAR(32) NOT NULL,
                version      VARCHAR(16) NOT NULL,
                agreed_at    TIMESTAMPTZ NOT NULL,
                withdrawn_at TIMESTAMPTZ
            );
            CREATE VIEW account.consent_current AS
            SELECT DISTINCT ON (account_id, kind) account_id, kind, (withdrawn_at IS NULL) AS active
            FROM account.consent
            ORDER BY account_id, kind, agreed_at DESC, id DESC;
            ALTER TABLE account.consent OWNER TO dotori_account;
            ALTER VIEW account.consent_current OWNER TO dotori_account;
            GRANT USAGE ON SCHEMA account TO dotori_guide;
            GRANT SELECT ON account.consent_current TO dotori_guide;
            INSERT INTO account.consent (account_id, kind, version, agreed_at, withdrawn_at) VALUES
                ('acc_dev_1', 'AI_OVERSEAS_TRANSFER', 'dev', '2026-12-18T00:00:00Z', NULL),
                ('acc_dev_2', 'AI_OVERSEAS_TRANSFER', 'new', '2026-12-20T00:00:00Z', NULL),
                ('acc_dev_2', 'AI_OVERSEAS_TRANSFER', 'old', '2026-12-18T00:00:00Z', '2026-12-19T00:00:00Z'),
                ('acc_dev_3', 'AI_OVERSEAS_TRANSFER', 'dev', '2026-12-18T00:00:00Z', '2026-12-21T00:00:00Z');
            """;

    EmbeddedPostgres pg;

    @BeforeEach
    void start() throws Exception {
        pg = TestDb.start();
        run("postgres", "CREATE ROLE dotori_account LOGIN; CREATE SCHEMA account AUTHORIZATION dotori_account");
    }

    @AfterEach
    void stop() throws Exception {
        pg.close();
    }

    @Test
    void newDatabase() throws Exception {
        flyway(false).migrate();
        assertThat(query("SELECT count(*) FROM account.consent_event")).containsExactly("0");
        assertGuideReadsOnlyTheView();
    }

    @Test
    void databaseWithOldSeedNeedsBaselineOnceAndKeepsConsents() throws Exception {
        run("postgres", OLD_SEED);
        // 기준선 없이는 켜지지 않음(지금 홈서버에서 계정 서비스를 켜면 나는 오류)
        assertThatThrownBy(() -> flyway(false).migrate()).hasMessageContaining("non-empty schema");
        flyway(true).migrate();
        checkOldConsentsKept();
        // 다음부터는 설정 없이 켜짐
        assertThat(flyway(false).migrate().migrationsExecuted).isZero();
    }

    @Test
    void oldSeedArrivedAfterV3() throws Exception {
        Flyway.configure().configuration(flyway(false).getConfiguration()).target("3").load().migrate();
        run("postgres", OLD_SEED);
        flyway(false).migrate();
        checkOldConsentsKept();
    }

    private void checkOldConsentsKept() throws Exception {
        assertThat(query("SELECT account_id || ' ' || active FROM account.consent_current ORDER BY 1"))
                .containsExactly("acc_dev_1 true", "acc_dev_2 true", "acc_dev_3 false");
        assertThat(query("SELECT id || ' ' || status FROM account.account ORDER BY 1"))
                .containsExactly("acc_dev_1 ACTIVE", "acc_dev_2 ACTIVE", "acc_dev_3 ACTIVE");
        assertThat(query("SELECT coalesce(to_regclass('account.consent')::text, 'gone')")).containsExactly("gone");
        assertGuideReadsOnlyTheView();
    }

    private void assertGuideReadsOnlyTheView() throws Exception {
        run("dotori_guide", "SELECT * FROM account.consent_current");
        for (String sql : List.of("SELECT * FROM account.consent_event", "SELECT * FROM account.account",
                "DELETE FROM account.consent_event", "INSERT INTO account.consent_event (agreed) VALUES (true)")) {
            assertThatThrownBy(() -> run("dotori_guide", sql)).as(sql)
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("42501"));
        }
    }

    private Flyway flyway(boolean baseline) {
        return Flyway.configure().dataSource(pg.getDatabase("dotori_account", "postgres"))
                .schemas("account").defaultSchema("account")
                .baselineOnMigrate(baseline).baselineVersion("0").load();
    }

    private void run(String user, String sql) throws SQLException {
        try (var c = pg.getDatabase(user, "postgres").getConnection(); var s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private List<String> query(String sql) throws SQLException {
        try (var c = pg.getPostgresDatabase().getConnection(); var s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            List<String> out = new ArrayList<>();
            while (rs.next()) {
                out.add(rs.getString(1));
            }
            return out;
        }
    }
}
