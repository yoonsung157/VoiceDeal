package com.voicedeal.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Full application context on a throwaway schema in voicedeal_test (scripts/local-db.ps1 test-db, test-env).
 * All subclasses share one schema and one cached context; the schema is dropped when the test JVM exits.
 * Skipped when TEST_DB_URL is not set.
 */
@SpringBootTest
@AutoConfigureMockMvc
@RequiresTestDatabase
public abstract class PostgresIntegrationTest {

	private static final String URL = System.getenv("TEST_DB_URL");
	private static final String USER = System.getenv("TEST_DB_USER");
	private static final String PASSWORD = System.getenv("TEST_DB_PASSWORD");
	protected static final String SCHEMA = "vd_it_" + UUID.randomUUID().toString().replace("-", "");

	static {
		if (URL != null && !URL.isBlank()) {
			Runtime.getRuntime().addShutdownHook(new Thread(PostgresIntegrationTest::dropSchema));
		}
	}

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected JdbcClient jdbc;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", () -> URL + (URL.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
		registry.add("spring.datasource.username", () -> USER);
		registry.add("spring.datasource.password", () -> PASSWORD);
		registry.add("spring.flyway.schemas", () -> SCHEMA);
		// The seven poker timer polls the DB every second; off here like the dev-profile tests (application-dev.properties).
		registry.add("voicedeal.seven-poker.scheduler", () -> "false");
		registry.add("voicedeal.holdem.scheduler", () -> "false");
		registry.add("voicedeal.hilo.scheduler", () -> "false");
		registry.add("voicedeal.live-tables.scheduler", () -> "false");
	}

	protected ApiClient newClient() {
		return new ApiClient(mvc);
	}

	/** Unique per call so tests sharing the schema and the in-memory login limiter never collide. */
	protected static String uniqueLoginId() {
		return "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
	}

	private static void dropSchema() {
		try (Connection connection = DriverManager.getConnection(URL, USER, PASSWORD); Statement statement = connection.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		} catch (SQLException e) {
			System.err.println("Could not drop test schema " + SCHEMA + ": " + e.getMessage());
		}
	}
}
