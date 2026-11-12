package com.voicedeal.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * Once per test JVM, before any test runs, removes throwaway schemas older than six hours
 * (see {@link StaleTestSchemas}). Registered in META-INF/services so no test class has to opt in.
 * Does nothing without TEST_DB_URL, and a failure here never fails the build.
 */
public class StaleTestSchemaCleanup implements LauncherSessionListener {

	static final Duration MAX_AGE = Duration.ofHours(6);

	@Override
	public void launcherSessionOpened(LauncherSession session) {
		String url = System.getenv("TEST_DB_URL");
		if (url == null || url.isBlank()) return;
		try (Connection connection = DriverManager.getConnection(url, System.getenv("TEST_DB_USER"), System.getenv("TEST_DB_PASSWORD"))) {
			List<String> dropped = StaleTestSchemas.dropOlderThan(connection, MAX_AGE);
			if (!dropped.isEmpty()) System.out.println("Dropped " + dropped.size() + " stale test schema(s): " + String.join(", ", dropped));
		} catch (SQLException e) {
			System.err.println("Skipped stale test schema cleanup: " + e.getMessage());
		}
	}
}
