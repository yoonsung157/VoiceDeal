package com.voicedeal.raccoonhunt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.user.UserService;

/**
 * 너구리 찾기 판·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class RaccoonHuntRoundIntegrationTest {

	private static final String SCHEMA = "vd_it_" + UUID.randomUUID().toString().replace("-", "");

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		String url = System.getenv("TEST_DB_URL");
		registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
		registry.add("spring.datasource.username", () -> System.getenv("TEST_DB_USER"));
		registry.add("spring.datasource.password", () -> System.getenv("TEST_DB_PASSWORD"));
		registry.add("spring.flyway.schemas", () -> SCHEMA);
	}

	@AfterAll
	static void dropSchema() throws SQLException {
		try (Connection admin = DriverManager.getConnection(System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USER"),
				System.getenv("TEST_DB_PASSWORD")); Statement statement = admin.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		}
	}

	/** 다음 판들의 [들어간 동굴, 나온 동굴]. 비어 있으면 실제 무작위로 정한다. */
	static class ScriptedBurrow extends RaccoonHuntBurrow {

		final Deque<int[]> next = new ArrayDeque<>();

		@Override
		public synchronized int[] run() {
			int[] scripted = next.poll();
			return scripted != null ? scripted : super.run();
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedBurrow scriptedBurrow() {
			return new ScriptedBurrow();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	RaccoonHuntRoundService rounds;

	@Autowired
	ScriptedBurrow burrow;

	@BeforeEach
	void clearScript() {
		burrow.next.clear();
	}

	@Test
	void winDebitsThenPaysAndRecordsEverything() {
		long userId = newUser();
		burrow.next.add(new int[] { 1, 3 });

		var response = rounds.hunt(userId, request(0, 3, 1_000));

		assertThat(response.roundNo()).isEqualTo(1);
		assertThat(response.entryCave()).isEqualTo(1);
		assertThat(response.exitCave()).isEqualTo(3);
		assertThat(response.outcome()).isEqualTo(RaccoonHuntGame.Outcome.WIN);
		assertThat(response.payout()).isEqualTo(2_900);
		assertThat(response.balanceAfter()).isEqualTo(11_900);
		assertThat(balance(userId)).isEqualTo(11_900);
		assertThat(jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list())
				.containsExactly("BET_DEBIT:-1000:9000", "SETTLEMENT:2900:11900");
		assertThat(jdbc.sql("SELECT target || ':' || status || ':' || outcome || ':' || payout_amount FROM bets WHERE round_id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("RH_CAVE_3:SETTLED:WIN:2900");
		assertThat(jdbc.sql("SELECT entry_cave || ',' || exit_cave FROM raccoon_hunt_results WHERE round_id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("1,3");
		assertThat(jdbc.sql("SELECT status || ':' || (rules_snapshot->>'gameType') FROM game_rounds WHERE id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("SETTLED:RACCOON_HUNT");
	}

	@Test
	void losingHuntCreatesNoSettlementTransaction() {
		long userId = newUser();
		burrow.next.add(new int[] { 2, 2 });

		var response = rounds.hunt(userId, request(0, 1, 500));

		assertThat(response.outcome()).isEqualTo(RaccoonHuntGame.Outcome.LOSE);
		assertThat(response.payout()).isZero();
		assertThat(balance(userId)).isEqualTo(9_500);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isZero();
	}

	@Test
	void retrySameRequestReturnsStoredResultAndDebitsOnce() throws Exception {
		long userId = newUser();
		UUID requestId = UUID.randomUUID();
		String body = body(requestId, 0, 2, 1_000);

		String first = mvc.perform(post("/api/raccoon-hunt/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String second = mvc.perform(post("/api/raccoon-hunt/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(second).isEqualTo(first);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);

		mvc.perform(post("/api/raccoon-hunt/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body(requestId, 0, 1, 1_000)))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
		mvc.perform(get("/api/requests/" + requestId).header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.actionType").value("RACCOON_HUNT_PLAY"));
	}

	@Test
	void staleStateAndInsufficientBalanceChangeNothing() {
		long userId = newUser();
		rounds.hunt(userId, request(0, 1, 100));

		assertThatThrownBy(() -> rounds.hunt(userId, request(0, 1, 100)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		setBalance(userId, 250);
		assertThatThrownBy(() -> rounds.hunt(userId, request(1, 2, 300)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));

		assertThat(balance(userId)).isEqualTo(250);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
	}

	@Test
	void seatedInSevenPokerCannotHunt() throws Exception {
		long userId = newUser();
		mvc.perform(post("/api/seven-poker/rooms").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"name\":\"raccoon hunt test\"}"))
				.andExpect(status().isOk());

		assertThatThrownBy(() -> rounds.hunt(userId, request(0, 1, 100)))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.code()).isEqualTo("SEATED_IN_SEVEN_POKER"));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	@Test
	void httpValidationAndState() throws Exception {
		long userId = newUser();

		mvc.perform(post("/api/raccoon-hunt/rounds").contentType(MediaType.APPLICATION_JSON)
				.content(body(UUID.randomUUID(), 0, 1, 100)))
				.andExpect(status().isUnauthorized());
		for (String bad : new String[] { body(UUID.randomUUID(), 0, 1, 150), body(UUID.randomUUID(), 0, 4, 100),
				body(UUID.randomUUID(), 0, 0, 100), body(UUID.randomUUID(), 0, 1, 10_100) }) {
			mvc.perform(post("/api/raccoon-hunt/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
					.contentType(MediaType.APPLICATION_JSON).content(bad))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BET"));
		}
		mvc.perform(post("/api/raccoon-hunt/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content("{\"stake\":100,\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(get("/api/raccoon-hunt/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(10_000))
				.andExpect(jsonPath("$.lastRoundNo").value(0));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	private long newUser() {
		return users.create("raccoon").userId();
	}

	private static RaccoonHuntRoundService.HuntRequest request(int expectedRoundNo, int cave, long stake) {
		return new RaccoonHuntRoundService.HuntRequest(UUID.randomUUID(), cave, stake, expectedRoundNo);
	}

	private static String body(UUID requestId, int expectedRoundNo, int cave, long stake) {
		return "{\"requestId\":\"" + requestId + "\",\"expectedRoundNo\":" + expectedRoundNo + ",\"cave\":" + cave
				+ ",\"stake\":" + stake + "}";
	}

	private long balance(long userId) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = ?").param(userId).query(Long.class).single();
	}

	private void setBalance(long userId, long balance) {
		jdbc.sql("UPDATE users SET chip_balance = ? WHERE id = ?").param(balance).param(userId).update();
	}

	private long count(String sql, long userId) {
		return jdbc.sql(sql).param(userId).query(Long.class).single();
	}
}
