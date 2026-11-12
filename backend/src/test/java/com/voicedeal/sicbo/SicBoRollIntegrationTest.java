package com.voicedeal.sicbo;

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
import java.util.List;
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
import com.voicedeal.sicbo.SicBoRollService.BetRequest;
import com.voicedeal.user.UserService;

/**
 * 다이사이 굴리기·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class SicBoRollIntegrationTest {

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

	/** 다음 판들의 주사위. 비어 있으면 실제 난수를 쓴다. */
	static class ScriptedDice extends SicBoDice {

		final Deque<int[]> next = new ArrayDeque<>();

		@Override
		public synchronized int[] next() {
			int[] scripted = next.poll();
			return scripted != null ? scripted : super.next();
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedDice scriptedDice() {
			return new ScriptedDice();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	SicBoRollService rolls;

	@Autowired
	ScriptedDice dice;

	@BeforeEach
	void clearScript() {
		dice.next.clear();
	}

	@Test
	void rollDebitsEachSpotThenPaysWinnersAndRecordsEverything() {
		long userId = newUser();
		dice.next.add(new int[] { 2, 5, 2 });

		var response = rolls.roll(userId, request(0, bet("SMALL", 1_000), bet("PAIR_25", 200), bet("DOUBLE_5", 100)));

		assertThat(response.roundNo()).isEqualTo(1);
		assertThat(response.dice()).containsExactly(2, 5, 2);
		assertThat(response.total()).isEqualTo(9);
		assertThat(response.totalStake()).isEqualTo(1_300);
		assertThat(response.totalPayout()).isEqualTo(3_200);
		assertThat(response.balanceAfter()).isEqualTo(11_900);
		assertThat(balance(userId)).isEqualTo(11_900);

		assertThat(jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list())
				.containsExactly("BET_DEBIT:-1000:9000", "BET_DEBIT:-200:8800", "BET_DEBIT:-100:8700",
						"SETTLEMENT:2000:10700", "SETTLEMENT:1200:11900");
		assertThat(jdbc.sql("""
				SELECT target || ':' || status || ':' || outcome || ':' || payout_amount FROM bets
				WHERE round_id = ? ORDER BY id
				""").param(response.roundId()).query(String.class).list())
				.containsExactly("SIC_BO_SMALL:SETTLED:WIN:2000", "SIC_BO_PAIR_25:SETTLED:WIN:1200",
						"SIC_BO_DOUBLE_5:SETTLED:LOSE:0");
		assertThat(jdbc.sql("SELECT die_1 || ',' || die_2 || ',' || die_3 FROM sic_bo_results WHERE round_id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("2,5,2");
		assertThat(jdbc.sql("SELECT status || ':' || (rules_snapshot->>'gameType') FROM game_rounds WHERE id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("SETTLED:SIC_BO");
	}

	@Test
	void losingRollCreatesNoSettlementTransaction() {
		long userId = newUser();
		dice.next.add(new int[] { 3, 3, 3 });

		var response = rolls.roll(userId, request(0, bet("BIG", 500), bet("ODD", 500)));

		assertThat(response.triple()).isTrue();
		assertThat(response.totalPayout()).isZero();
		assertThat(balance(userId)).isEqualTo(9_000);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isZero();
	}

	@Test
	void retrySameRequestReturnsStoredResultAndDebitsOnce() throws Exception {
		long userId = newUser();
		UUID requestId = UUID.randomUUID();
		String body = body(requestId, 0, "BIG", 1_000);

		String first = mvc.perform(post("/api/sic-bo/rolls").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String second = mvc.perform(post("/api/sic-bo/rolls").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(second).isEqualTo(first);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);

		mvc.perform(post("/api/sic-bo/rolls").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body(requestId, 0, "SMALL", 1_000)))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
		mvc.perform(get("/api/requests/" + requestId).header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.actionType").value("SIC_BO_ROLL"));
	}

	@Test
	void retryWithTheSameBetsInAnotherOrderIsTheSameRequest() {
		// 2026-11-11 점검 ⑭: 순서만 다른 같은 베팅은 충돌이 아니라 저장된 결과를 돌려준다.
		long userId = newUser();
		dice.next.add(new int[] { 1, 2, 4 });
		UUID requestId = UUID.randomUUID();
		var first = rolls.roll(userId, new SicBoRollService.RollRequest(requestId, List.of(bet("BIG", 100), bet("SMALL", 200)), 0));
		var second = rolls.roll(userId, new SicBoRollService.RollRequest(requestId, List.of(bet("SMALL", 200), bet("BIG", 100)), 0));
		assertThat(second).isEqualTo(first);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(2);
	}

	@Test
	void staleStateAndInsufficientBalanceChangeNothing() {
		long userId = newUser();
		dice.next.add(new int[] { 1, 2, 4 });
		rolls.roll(userId, request(0, bet("BIG", 100)));

		assertThatThrownBy(() -> rolls.roll(userId, request(0, bet("BIG", 100))))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		setBalance(userId, 250);
		assertThatThrownBy(() -> rolls.roll(userId, request(1, bet("BIG", 200), bet("SMALL", 100))))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));

		assertThat(balance(userId)).isEqualTo(250);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
	}

	@Test
	void seatedInSevenPokerCannotRoll() throws Exception {
		long userId = newUser();
		mvc.perform(post("/api/seven-poker/rooms").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"name\":\"sic bo test\"}"))
				.andExpect(status().isOk());

		assertThatThrownBy(() -> rolls.roll(userId, request(0, bet("BIG", 100))))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.code()).isEqualTo("SEATED_IN_SEVEN_POKER"));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	@Test
	void httpValidationAndState() throws Exception {
		long userId = newUser();

		mvc.perform(post("/api/sic-bo/rolls").contentType(MediaType.APPLICATION_JSON)
				.content(body(UUID.randomUUID(), 0, "BIG", 100)))
				.andExpect(status().isUnauthorized());
		// 1조를 넘는 금액은 넘침 전에 400으로 거절한다(2026-11-11 점검 ⑬, 예전에는 DB 제약에 걸려 500).
		for (String bad : new String[] { body(UUID.randomUUID(), 0, "BIG", 150), body(UUID.randomUUID(), 0, "TOTAL_3", 100),
				body(UUID.randomUUID(), 0, "BIG", 9_000_000_000_000_000_000L),
				"{\"requestId\":\"" + UUID.randomUUID() + "\",\"expectedRoundNo\":0,\"bets\":[]}",
				"{\"requestId\":\"" + UUID.randomUUID() + "\",\"expectedRoundNo\":0,\"bets\":["
						+ "{\"spot\":\"BIG\",\"stake\":100},{\"spot\":\"BIG\",\"stake\":100}]}" }) {
			mvc.perform(post("/api/sic-bo/rolls").header(DevHeaderAuthenticationFilter.HEADER, userId)
					.contentType(MediaType.APPLICATION_JSON).content(bad))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BET"));
		}
		mvc.perform(post("/api/sic-bo/rolls").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content("{\"bets\":[],\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(get("/api/sic-bo/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(10_000))
				.andExpect(jsonPath("$.lastRoundNo").value(0));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	private long newUser() {
		return users.create("roller").userId();
	}

	private static BetRequest bet(String spot, long stake) {
		return new BetRequest(spot, stake);
	}

	private static SicBoRollService.RollRequest request(int expectedRoundNo, BetRequest... bets) {
		return new SicBoRollService.RollRequest(UUID.randomUUID(), List.of(bets), expectedRoundNo);
	}

	private static String body(UUID requestId, int expectedRoundNo, String spot, long stake) {
		return "{\"requestId\":\"" + requestId + "\",\"expectedRoundNo\":" + expectedRoundNo + ",\"bets\":[{\"spot\":\""
				+ spot + "\",\"stake\":" + stake + "}]}";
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
