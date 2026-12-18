package DGU_AI_LAB.admin_be.domain.users.repository;

import java.sql.DriverManager;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import static org.assertj.core.api.Assertions.assertThat;

/** MySQL 호환 H2에서 신규 SQL의 기존 행 보존과 진행 중 작업 이관을 확인한다. 운영 DB는 사용하지 않는다. */
class ClusterMigrationSqlTest {
    @Test
    void oldHomeRowsAndInFlightFarmPasswordJobKeepTheirIdentity() throws Exception {
        try (var conn = DriverManager.getConnection("jdbc:h2:mem:cluster-migration;MODE=MySQL");
             var stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE home_cleanups(user_id BIGINT, status VARCHAR(20))");
            stmt.execute("INSERT INTO home_cleanups VALUES(1, 'PROCESSING')");
            stmt.execute("CREATE TABLE users(user_id BIGINT PRIMARY KEY, ubuntu_username VARCHAR(100))");
            stmt.execute("CREATE TABLE change_request(change_request_id BIGINT PRIMARY KEY, status VARCHAR(20), updated_at DATETIME(6))");
            stmt.execute("CREATE TABLE password_reset_requests(password_reset_request_id BIGINT PRIMARY KEY, user_id BIGINT, change_request_id BIGINT, job_id BIGINT)");
            stmt.execute("INSERT INTO users VALUES(1,'alice')");
            stmt.execute("INSERT INTO change_request VALUES(10,'PROCESSING','2026-12-19 00:00:00'),(11,'PENDING','2026-12-19 00:00:00')");
            stmt.execute("INSERT INTO password_reset_requests VALUES(12,1,10,77),(13,1,11,NULL)");
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/migration/V30__home_cleanup_cluster.sql"));
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/migration/V31__password_reset_targets.sql"));
            try (var rows = stmt.executeQuery("SELECT server_name FROM home_cleanups")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("FARM");
            }
            try (var rows = stmt.executeQuery("SELECT * FROM password_reset_targets")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong("password_reset_request_id")).isEqualTo(12L);
                assertThat(rows.getString("server_name")).isEqualTo("FARM");
                assertThat(rows.getString("state")).isEqualTo("WAITING");
                assertThat(rows.getLong("operation_id")).isEqualTo(12L);
                assertThat(rows.getLong("job_id")).isEqualTo(77L);
                assertThat(rows.next()).isFalse();
            }
        }
    }
}
