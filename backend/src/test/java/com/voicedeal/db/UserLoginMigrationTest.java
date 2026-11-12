package com.voicedeal.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.voicedeal.support.TestSchema;

/**
 * V5 must upgrade a database that already has users from the pre-login dev flow (another PC's local DB)
 * instead of failing: they get dev_<id> login IDs and a password marker that can never match.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
class UserLoginMigrationTest {

	private final TestSchema schema = TestSchema.create("test");

	private Flyway flyway(String target) {
		return schema.flyway().target(target).load();
	}

	@AfterEach
	void dropSchema() throws SQLException {
		schema.drop();
	}

	@Test
	void backfillsExistingDevUsersWithUnusableLogins() throws SQLException {
		flyway("4").migrate();
		long devUser;
		try (Connection connection = TestSchema.connect(); Statement statement = connection.createStatement()) {
			statement.execute("SET search_path TO " + schema);
			try (ResultSet inserted = statement.executeQuery("INSERT INTO users (nickname, chip_balance) VALUES ('윤성', 10000) RETURNING id")) {
				inserted.next();
				devUser = inserted.getLong(1);
			}
		}

		flyway("latest").migrate();

		try (Connection connection = TestSchema.connect(); Statement statement = connection.createStatement()) {
			statement.execute("SET search_path TO " + schema);
			try (ResultSet row = statement.executeQuery("SELECT login_id, password_hash, status, chip_balance FROM users WHERE id = " + devUser)) {
				assertThat(row.next()).isTrue();
				assertThat(row.getString("login_id")).isEqualTo("dev_" + devUser);
				assertThat(row.getString("password_hash")).isEqualTo("!dev-user-no-login");
				assertThat(row.getString("status")).isEqualTo("ACTIVE");
				assertThat(row.getLong("chip_balance")).isEqualTo(10_000);
			}
		}
	}
}
