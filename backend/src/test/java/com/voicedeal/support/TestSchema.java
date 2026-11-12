package com.voicedeal.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * 통합 테스트가 테스트 DB(voicedeal_test, scripts/local-db.ps1 test-db·test-env)에 만드는 임시 스키마 하나.
 * 이름 짓기·앱 접속 설정·지우기를 여기 한 곳에 둔다(2026-11-12 기술 2). 예전에는 테스트마다 같은 코드를 복사해
 * 새 설정을 더할 때 빠뜨리기 쉬웠다.
 * <p>
 * 이름은 {@code vd_<약어>_<32자리 16진수>}라 끊긴 실행이 남긴 스키마를 {@link StaleTestSchemas}가 알아보고 지운다.
 * TEST_DB_URL이 없으면 쓰는 테스트는 {@code @EnabledIfEnvironmentVariable}·{@link RequiresTestDatabase}로 건너뛴다.
 */
public final class TestSchema {

	public static final String URL = System.getenv("TEST_DB_URL");
	public static final String USER = System.getenv("TEST_DB_USER");
	public static final String PASSWORD = System.getenv("TEST_DB_PASSWORD");

	/** 앱의 예약 작업(1초마다 DB 조회). 지운 스키마에서 돌지 않게 통합 테스트에서는 모두 끄고, 필요한 테스트는 서비스를 직접 부른다. */
	private static final String[] SCHEDULERS = { "voicedeal.seven-poker.scheduler", "voicedeal.holdem.scheduler",
			"voicedeal.hilo.scheduler", "voicedeal.live-tables.scheduler" };

	private final String name;

	private TestSchema(String name) {
		this.name = name;
	}

	/** abbreviation은 소문자·숫자로 된 테스트 약어다(예: 7p, it). */
	public static TestSchema create(String abbreviation) {
		if (!abbreviation.matches("[a-z0-9]+")) {
			throw new IllegalArgumentException("schema abbreviation: " + abbreviation);
		}
		return new TestSchema("vd_" + abbreviation + "_" + UUID.randomUUID().toString().replace("-", ""));
	}

	public String name() {
		return name;
	}

	/** 앱이 이 스키마를 기본으로 쓰고 Flyway도 여기에 마이그레이션하며, 예약 작업은 끈다. */
	public void register(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", () -> URL + (URL.contains("?") ? "&" : "?") + "currentSchema=" + name);
		registry.add("spring.datasource.username", () -> USER);
		registry.add("spring.datasource.password", () -> PASSWORD);
		registry.add("spring.flyway.schemas", () -> name);
		for (String scheduler : SCHEDULERS) {
			registry.add(scheduler, () -> "false");
		}
	}

	/** 앱 없이 마이그레이션만 돌리는 테스트용. 스키마가 없으면 만든다. */
	public FluentConfiguration flyway() {
		return Flyway.configure().dataSource(URL, USER, PASSWORD).schemas(name).createSchemas(true);
	}

	/** 테스트 DB에 새로 접속한다(search_path는 바꾸지 않는다). */
	public static Connection connect() throws SQLException {
		return DriverManager.getConnection(URL, USER, PASSWORD);
	}

	public void drop() throws SQLException {
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + name + " CASCADE");
		}
	}

	/** JVM 종료 때처럼 던질 곳이 없을 때. 실패하면 알리기만 하고, 남은 스키마는 다음 실행의 자동 정리가 지운다. */
	public void dropQuietly() {
		try {
			drop();
		} catch (SQLException e) {
			System.err.println("Could not drop test schema " + name + ": " + e.getMessage());
		}
	}

	@Override
	public String toString() {
		return name;
	}
}
