package com.voicedeal.support;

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

	protected static final TestSchema SCHEMA = TestSchema.create("it");

	static {
		if (TestSchema.URL != null && !TestSchema.URL.isBlank()) {
			Runtime.getRuntime().addShutdownHook(new Thread(SCHEMA::dropQuietly));
		}
	}

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected JdbcClient jdbc;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		SCHEMA.register(registry);
	}

	protected ApiClient newClient() {
		return new ApiClient(mvc);
	}

	/** Unique per call so tests sharing the schema and the in-memory login limiter never collide. */
	protected static String uniqueLoginId() {
		return "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
	}
}
