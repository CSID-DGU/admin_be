package DGU_AI_LAB.admin_be.domain.users.repository;

import java.sql.DriverManager;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import static org.assertj.core.api.Assertions.*;

class ClusterMigrationSqlTest {
    private void seed(java.sql.Connection conn, String status) throws Exception {
        try (var s = conn.createStatement()) {
            s.execute("CREATE TABLE change_request(change_request_id BIGINT PRIMARY KEY, status VARCHAR(20))");
            s.execute("CREATE TABLE password_reset_requests(password_reset_request_id BIGINT PRIMARY KEY, user_id BIGINT, change_request_id BIGINT, job_id BIGINT)");
            s.execute("INSERT INTO change_request VALUES(10,'" + status + "'),(11,'PENDING')");
            s.execute("INSERT INTO password_reset_requests VALUES(12,1,10,77),(13,2,11,NULL)");
        }
    }

    @Test
    void preservesFinishedAndPendingRowsWithoutInventingClusterHistory() throws Exception {
        try (var conn = DriverManager.getConnection("jdbc:h2:mem:password-new;MODE=MySQL")) {
            seed(conn, "FULFILLED");
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/migration/V31__password_reset_targets.sql"));
            try (var s = conn.createStatement(); var rows = s.executeQuery("SELECT COUNT(*) FROM password_reset_targets")) {
                rows.next();
                assertThat(rows.getInt(1)).isZero();
            }
            try (var s = conn.createStatement(); var rows = s.executeQuery("SELECT password_reset_request_id, job_id FROM password_reset_requests ORDER BY 1")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isEqualTo(12L);
                assertThat(rows.getLong(2)).isEqualTo(77L);
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isEqualTo(13L);
                assertThat(rows.getObject(2)).isNull();
                assertThat(rows.next()).isFalse();
            }
        }
    }

    @Test
    void blocksMigrationBeforeSchemaChangesWhenAnyPasswordJobIsInFlight() throws Exception {
        try (var conn = DriverManager.getConnection("jdbc:h2:mem:password-blocked;MODE=MySQL")) {
            seed(conn, "PROCESSING");
            assertThatThrownBy(() -> ScriptUtils.executeSqlScript(conn,
                    new ClassPathResource("db/migration/V31__password_reset_targets.sql"))).isInstanceOf(RuntimeException.class);
            try (var s = conn.createStatement(); var rows = s.executeQuery(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME='PASSWORD_RESET_REQUESTS' AND COLUMN_NAME='ROLLBACK_HASH'")) {
                rows.next();
                assertThat(rows.getInt(1)).isZero();
            }
        }
    }
}
