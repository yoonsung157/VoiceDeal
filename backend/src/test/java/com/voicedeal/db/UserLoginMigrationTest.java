package com.voicedeal.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * V5 must upgrade a database that already has users from the pre-login dev flow (another PC's local DB)
 * instead of failing: they get dev_<id> login IDs and a password marker that can never match.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
class UserLoginMigrationTest {

	private final String url = System.getenv("TEST_DB_URL");
	private final String user = System.getenv("TEST_DB_USER");
	private final String password = System.getenv("TEST_DB_PASSWORD");
	private final String schema = "vd_test_" + UUID.randomUUID().toString().replace("-", "");

	private Flyway flyway(String target) {
		return Flyway.configure().dataSource(url, user, password).schemas(schema).createSchemas(true).target(target).load();
	}

	@AfterEach
	void dropSchema() throws SQLException {
		try (Connection connection = DriverManager.getConnection(url, user, password); Statement statement = connection.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
		}
	}

	@Test
	void backfillsExistingDevUsersWithUnusableLogins() throws SQLException {
		flyway("4").migrate();
		long devUser;
		try (Connection connection = DriverManager.getConnection(url, user, password); Statement statement = connection.createStatement()) {
			statement.execute("SET search_path TO " + schema);
			try (ResultSet inserted = statement.executeQuery("INSERT INTO users (nickname, chip_balance) VALUES ('윤성', 10000) RETURNING id")) {
				inserted.next();
				devUser = inserted.getLong(1);
			}
		}

		flyway("latest").migrate();

		try (Connection connection = DriverManager.getConnection(url, user, password); Statement statement = connection.createStatement()) {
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
