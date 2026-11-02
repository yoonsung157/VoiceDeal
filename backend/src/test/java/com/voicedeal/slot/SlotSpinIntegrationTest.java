package com.voicedeal.slot;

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
 * 슬롯 스핀·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class SlotSpinIntegrationTest {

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

	/** 다음 스핀들의 멈춤 위치. 비어 있으면 실제 난수를 쓴다. */
	static class ScriptedStops extends SlotStops {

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
		ScriptedStops scriptedStops() {
			return new ScriptedStops();
		}
	}

	// SlotMachineTest와 같은 위치: 가운데 7 한 줄 + 아래 체리 한 줄(105배), 당첨 없음, 위 체리 한 줄(5배)
	private static final int[] SEVENS = { 8, 8, 25 };
	private static final int[] NOTHING = { 0, 4, 10 };
	private static final int[] ONE_CHERRY_LINE = { 0, 1, 10 };

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	SlotSpinService spins;

	@Autowired
	ScriptedStops stops;

	@BeforeEach
	void clearScript() {
		stops.next.clear();
	}

	@Test
	void winningSpinDebitsThenPaysAndRecordsEverything() {
		long userId = newUser();
		stops.next.add(SEVENS);

		var response = spins.spin(userId, request(100, 0));

		assertThat(response.roundNo()).isEqualTo(1);
		assertThat(response.outcome()).isEqualTo(SlotMachine.Outcome.WIN);
		assertThat(response.totalMultiplier()).isEqualTo(105);
		assertThat(response.payout()).isEqualTo(2_100);
		assertThat(response.balanceAfter()).isEqualTo(12_000);
		assertThat(balance(userId)).isEqualTo(12_000);

		assertThat(jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list())
				.containsExactly("BET_DEBIT:-100:9900", "SETTLEMENT:2100:12000");
		assertThat(jdbc.sql("SELECT target || ':' || status || ':' || outcome || ':' || payout_amount FROM bets "
				+ "WHERE id = (SELECT bet_id FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT')")
				.param(userId).query(String.class).single()).isEqualTo("SLOT:SETTLED:WIN:2100");
		assertThat(jdbc.sql("""
				SELECT stops::text || '|' || (reels->0->>1) || '|' || (line_wins->0->>'line') || '|' || total_multiplier
				FROM slot_results WHERE round_id = ?
				""").param(response.roundId()).query(String.class).single())
				.isEqualTo("[8, 8, 25]|SEVEN|MIDDLE|105");
		assertThat(jdbc.sql("SELECT status || ':' || (rules_snapshot->>'gameType') FROM game_rounds WHERE id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("SETTLED:SLOT");
	}

	@Test
	void losingSpinCreatesNoSettlementTransaction() {
		long userId = newUser();
		stops.next.add(NOTHING);

		var response = spins.spin(userId, request(500, 0));

		assertThat(response.outcome()).isEqualTo(SlotMachine.Outcome.LOSE);
		assertThat(response.lineWins()).isEmpty();
		assertThat(balance(userId)).isEqualTo(9_500);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isZero();
	}

	@Test
	void singleCherryLineIsPushWithSettlement() {
		long userId = newUser();
		stops.next.add(NOTHING);
		spins.spin(userId, request(300, 0));
		stops.next.add(ONE_CHERRY_LINE);

		var response = spins.spin(userId, request(300, 1));

		assertThat(response.roundNo()).isEqualTo(2);
		assertThat(response.outcome()).isEqualTo(SlotMachine.Outcome.PUSH);
		assertThat(response.payout()).isEqualTo(300);
		assertThat(balance(userId)).isEqualTo(9_700);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isEqualTo(1);
	}

	@Test
	void retrySameRequestReturnsStoredResultAndDebitsOnce() throws Exception {
		long userId = newUser();
		UUID requestId = UUID.randomUUID();
		String body = body(requestId, 1_000, 0);

		String first = mvc.perform(post("/api/slot/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String second = mvc.perform(post("/api/slot/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(second).isEqualTo(first);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);

		mvc.perform(post("/api/slot/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body(requestId, 500, 0)))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
		mvc.perform(get("/api/requests/" + requestId).header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.actionType").value("SLOT_SPIN"));
	}

	@Test
	void staleStateAndInsufficientBalanceChangeNothing() {
		long userId = newUser();
		stops.next.add(NOTHING);
		spins.spin(userId, request(100, 0));

		assertThatThrownBy(() -> spins.spin(userId, request(100, 0)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		setBalance(userId, 50);
		assertThatThrownBy(() -> spins.spin(userId, request(100, 1)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));

		assertThat(balance(userId)).isEqualTo(50);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
	}

	@Test
	void seatedInSevenPokerCannotSpin() throws Exception {
		long userId = newUser();
		mvc.perform(post("/api/seven-poker/rooms").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"name\":\"slot test\"}"))
				.andExpect(status().isOk());

		assertThatThrownBy(() -> spins.spin(userId, request(100, 0)))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.code()).isEqualTo("SEATED_IN_SEVEN_POKER"));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	@Test
	void httpValidationAndState() throws Exception {
		long userId = newUser();

		mvc.perform(post("/api/slot/spins").contentType(MediaType.APPLICATION_JSON)
				.content(body(UUID.randomUUID(), 100, 0)))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/slot/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), 150, 0)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_STAKE"));
		mvc.perform(post("/api/slot/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content("{\"stake\":100,\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(get("/api/slot/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(10_000))
				.andExpect(jsonPath("$.lastRoundNo").value(0));
	}

	private long newUser() {
		return users.create("spinner").userId();
	}

	private static SlotSpinService.SpinRequest request(long stake, int expectedRoundNo) {
		return new SlotSpinService.SpinRequest(UUID.randomUUID(), stake, expectedRoundNo);
	}

	private static String body(UUID requestId, long stake, int expectedRoundNo) {
		return "{\"requestId\":\"" + requestId + "\",\"stake\":" + stake + ",\"expectedRoundNo\":" + expectedRoundNo
				+ "}";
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
