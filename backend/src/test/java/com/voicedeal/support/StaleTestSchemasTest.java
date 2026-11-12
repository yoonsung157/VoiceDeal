package com.voicedeal.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;

@RequiresTestDatabase
class StaleTestSchemasTest {

	private static Connection connect() throws SQLException {
		return DriverManager.getConnection(System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USER"), System.getenv("TEST_DB_PASSWORD"));
	}

	private static String hex() {
		return UUID.randomUUID().toString().replace("-", "");
	}

	/** A schema with a Flyway history whose only migration was installed {@code hoursAgo} hours ago. */
	private static void schemaMigrated(Statement sql, String schema, int hoursAgo) throws SQLException {
		sql.execute("CREATE SCHEMA " + schema);
		sql.execute("CREATE TABLE " + schema + ".flyway_schema_history (installed_on TIMESTAMP NOT NULL)");
		sql.execute("INSERT INTO " + schema + ".flyway_schema_history VALUES (now() - interval '" + hoursAgo + " hours')");
	}

	private static boolean exists(Statement sql, String schema) throws SQLException {
		try (ResultSet row = sql.executeQuery("SELECT count(*) FROM pg_namespace WHERE nspname = '" + schema + "'")) {
			row.next();
			return row.getInt(1) == 1;
		}
	}

	@Test
	void dropsOnlyOldThrowawaySchemas() throws SQLException {
		String old = "vd_zz_" + hex();
		String fresh = "vd_zz_" + hex();
		String handMade = "vd_chk_stale_" + hex().substring(0, 8);
		String noHistory = "vd_zz_" + hex();
		try (Connection connection = connect(); Statement sql = connection.createStatement()) {
			try {
				schemaMigrated(sql, old, 30);
				schemaMigrated(sql, fresh, 1);
				schemaMigrated(sql, handMade, 30);
				sql.execute("CREATE SCHEMA " + noHistory);

				assertThat(StaleTestSchemas.dropOlderThan(connection, Duration.ofHours(6))).contains(old).doesNotContain(fresh, handMade, noHistory);

				assertThat(exists(sql, old)).isFalse();
				assertThat(exists(sql, fresh)).isTrue();
				assertThat(exists(sql, handMade)).isTrue();
				assertThat(exists(sql, noHistory)).isTrue();
			} finally {
				for (String schema : new String[] { old, fresh, handMade, noHistory }) sql.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
			}
		}
	}
}
