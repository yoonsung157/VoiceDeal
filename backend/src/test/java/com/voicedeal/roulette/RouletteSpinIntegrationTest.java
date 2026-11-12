package com.voicedeal.roulette;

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
import com.voicedeal.roulette.RouletteWheel.Bet;
import com.voicedeal.user.UserService;

/**
 * 룰렛 한 판·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class RouletteSpinIntegrationTest {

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

	/** 다음 판들의 결과 숫자. 비어 있으면 실제 난수를 쓴다. */
	static class ScriptedNumbers extends RouletteNumbers {

		final Deque<Integer> next = new ArrayDeque<>();

		@Override
		public synchronized int next() {
			Integer scripted = next.poll();
			return scripted != null ? scripted : super.next();
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedNumbers scriptedNumbers() {
			return new ScriptedNumbers();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	RouletteSpinService spins;

	@Autowired
	ScriptedNumbers numbers;

	@BeforeEach
	void clearScript() {
		numbers.next.clear();
	}

	@Test
	void winningSpinDebitsTotalThenPaysAndRecordsEveryBet() {
		long userId = newUser();
		numbers.next.add(17);

		var response = spins.spin(userId, request(0, new Bet("17", 100), new Bet("RED", 400)));

		assertThat(response.roundNo()).isEqualTo(1);
		assertThat(response.number()).isEqualTo(17);
		assertThat(response.color()).isEqualTo("BLACK");
		assertThat(response.total()).isEqualTo(500);
		assertThat(response.outcome()).isEqualTo(RouletteWheel.Outcome.WIN);
		assertThat(response.payout()).isEqualTo(3_600);
		assertThat(response.balanceAfter()).isEqualTo(13_100);
		assertThat(balance(userId)).isEqualTo(13_100);

		assertThat(jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list())
				.containsExactly("BET_DEBIT:-500:9500", "SETTLEMENT:3600:13100");
		assertThat(jdbc.sql("SELECT target || ':' || stake_amount || ':' || status || ':' || outcome || ':' "
				+ "|| payout_amount FROM bets "
				+ "WHERE id = (SELECT bet_id FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT')")
				.param(userId).query(String.class).single()).isEqualTo("ROULETTE:500:SETTLED:WIN:3600");
		assertThat(jdbc.sql("""
				SELECT winning_number || '|' || jsonb_array_length(bets) || '|' || (bets->0->>'spot') || '|'
				    || (bets->1->>'won') || '|' || total_payout
				FROM roulette_results WHERE round_id = ?
				""").param(response.roundId()).query(String.class).single())
				.isEqualTo("17|2|17|false|3600");
		assertThat(jdbc.sql("SELECT status || ':' || (rules_snapshot->>'gameType') FROM game_rounds WHERE id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("SETTLED:ROULETTE");
		// 판·베팅을 처음부터 정산 상태로 넣어도 남는 값은 넣고 고칠 때와 같다(판 version 1, 정산 시각은 같은 트랜잭션 시각).
		assertThat(jdbc.sql("""
				SELECT r.version || ':' || (r.settled_at = r.started_at) || ':' || (b.settled_at = b.created_at)
				    || ':' || (b.settled_at = r.settled_at) || ':' || (u.updated_at = b.created_at)
				FROM game_rounds r JOIN bets b ON b.round_id = r.id JOIN session_players sp ON sp.id = b.session_player_id
				JOIN users u ON u.id = sp.user_id WHERE r.id = ?
				""").param(response.roundId()).query(String.class).single()).isEqualTo("1:true:true:true:true");
		assertThat(jdbc.sql("SELECT rules_snapshot->'payoutIncludingStake'->>'STRAIGHT' FROM game_rounds WHERE id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("36");
	}

	@Test
	void zeroLosesOutsideBetsWithoutSettlement() {
		long userId = newUser();
		numbers.next.add(0);

		var response = spins.spin(userId, request(0, new Bet("RED", 1_000), new Bet("ODD", 1_000)));

		assertThat(response.outcome()).isEqualTo(RouletteWheel.Outcome.LOSE);
		assertThat(response.payout()).isZero();
		assertThat(balance(userId)).isEqualTo(8_000);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isZero();
	}

	@Test
	void partialReturnIsLoseWithSettlement() {
		long userId = newUser();
		numbers.next.add(2);

		var response = spins.spin(userId, request(0, new Bet("RED", 300), new Bet("BLACK", 300), new Bet("5", 400)));

		assertThat(response.outcome()).isEqualTo(RouletteWheel.Outcome.LOSE);
		assertThat(response.payout()).isEqualTo(600);
		assertThat(balance(userId)).isEqualTo(9_600);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isEqualTo(1);
	}

	@Test
	void retrySameRequestReturnsStoredResultAndDebitsOnce() throws Exception {
		long userId = newUser();
		UUID requestId = UUID.randomUUID();
		String body = body(requestId, "[{\"spot\":\"RED\",\"amount\":500},{\"spot\":\"3\",\"amount\":100}]", 0);

		String first = mvc.perform(post("/api/roulette/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		// 자리 순서만 바뀐 재전송도 같은 요청이다.
		String second = mvc.perform(post("/api/roulette/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body(requestId, "[{\"spot\":\"3\",\"amount\":100},{\"spot\":\"RED\",\"amount\":500}]", 0)))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(second).isEqualTo(first);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);

		mvc.perform(post("/api/roulette/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body(requestId, "[{\"spot\":\"RED\",\"amount\":600}]", 0)))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
		mvc.perform(get("/api/requests/" + requestId).header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.actionType").value("ROULETTE_SPIN"));
	}

	@Test
	void staleStateAndInsufficientBalanceChangeNothing() {
		long userId = newUser();
		numbers.next.add(1);
		spins.spin(userId, request(0, new Bet("2", 100)));

		assertThatThrownBy(() -> spins.spin(userId, request(0, new Bet("2", 100))))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		setBalance(userId, 500);
		assertThatThrownBy(() -> spins.spin(userId, request(1, new Bet("RED", 300), new Bet("BLACK", 300))))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));

		assertThat(balance(userId)).isEqualTo(500);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
	}

	@Test
	void seatedInSevenPokerCannotSpin() throws Exception {
		long userId = newUser();
		mvc.perform(post("/api/seven-poker/rooms").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"name\":\"roulette test\"}"))
				.andExpect(status().isOk());

		assertThatThrownBy(() -> spins.spin(userId, request(0, new Bet("RED", 100))))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.code()).isEqualTo("SEATED_IN_SEVEN_POKER"));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	@Test
	void httpValidationAndState() throws Exception {
		long userId = newUser();

		mvc.perform(post("/api/roulette/spins").contentType(MediaType.APPLICATION_JSON)
				.content(body(UUID.randomUUID(), "[{\"spot\":\"RED\",\"amount\":100}]", 0)))
				.andExpect(status().isUnauthorized());
		for (String bets : List.of("[]", "[{\"spot\":\"RED\",\"amount\":150}]", "[{\"spot\":\"37\",\"amount\":100}]",
				"[{\"spot\":\"RED\",\"amount\":100},{\"spot\":\"RED\",\"amount\":100}]")) {
			mvc.perform(post("/api/roulette/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
					.contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), bets, 0)))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BETS"));
		}
		mvc.perform(post("/api/roulette/spins").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content("{\"bets\":[],\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(get("/api/roulette/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(10_000))
				.andExpect(jsonPath("$.lastRoundNo").value(0));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	private long newUser() {
		return users.create("roller").userId();
	}

	private static RouletteSpinService.SpinRequest request(int expectedRoundNo, Bet... bets) {
		return new RouletteSpinService.SpinRequest(UUID.randomUUID(), List.of(bets), expectedRoundNo);
	}

	private static String body(UUID requestId, String bets, int expectedRoundNo) {
		return "{\"requestId\":\"" + requestId + "\",\"bets\":" + bets + ",\"expectedRoundNo\":" + expectedRoundNo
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
