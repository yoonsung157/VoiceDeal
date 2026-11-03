package com.voicedeal.baccarat;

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
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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

import com.voicedeal.card.CardSource;
import com.voicedeal.chip.ChipService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.user.UserService;

/**
 * 게임 시작·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class BaccaratRoundIntegrationTest {

	private static final String SCHEMA = "vd_it_" + UUID.randomUUID().toString().replace("-", "");

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		String url = System.getenv("TEST_DB_URL");
		registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
		registry.add("spring.datasource.username", () -> System.getenv("TEST_DB_USER"));
		registry.add("spring.datasource.password", () -> System.getenv("TEST_DB_PASSWORD"));
		registry.add("spring.flyway.schemas", () -> SCHEMA);
		registry.add("spring.datasource.hikari.maximum-pool-size", () -> "10");
	}

	@AfterAll
	static void dropSchema() throws SQLException {
		try (Connection admin = DriverManager.getConnection(System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USER"),
				System.getenv("TEST_DB_PASSWORD")); Statement statement = admin.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		}
	}

	/** 다음 라운드들에 줄 카드 순서. 비어 있으면 실제 셔플을 쓴다. */
	static class ScriptedCards extends CardSourceFactory {

		final Deque<CardSource> next = new ArrayDeque<>();

		@Override
		public synchronized CardSource newRound() {
			CardSource scripted = next.poll();
			return scripted != null ? scripted : super.newRound();
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedCards scriptedCards() {
			return new ScriptedCards();
		}
	}

	// 배분 순서: 플레이어1, 뱅커1, 플레이어2, 뱅커2. 모두 내추럴이거나 스탠드라 4장으로 끝난다.
	private static final int[] PLAYER_WINS = { 9, 0, 0, 7 }; // 9 : 7, 둘 다 추가 카드 없음
	private static final int[] BANKER_WINS = { 7, 9, 0, 0 }; // 7 : 9
	private static final int[] TIE = { 9, 4, 0, 5 }; // 9 : 9

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	ChipService chips;

	@Autowired
	BaccaratRoundService rounds;

	@Autowired
	ScriptedCards cards;

	@BeforeEach
	void clearScript() {
		cards.next.clear();
	}

	@Test
	void signUpGrantsInitialChipsWithTransaction() {
		long userId = users.create("  테스터 ").userId();

		assertThat(balance(userId)).isEqualTo(10_000);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'INITIAL_GRANT' "
				+ "AND amount = 10000 AND balance_after = 10000", userId)).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM action_requests WHERE user_id = ? AND action_type = 'SIGN_UP'", userId))
				.isEqualTo(1);
		assertThat(jdbc.sql("SELECT nickname FROM users WHERE id = ?").param(userId).query(String.class).single())
				.isEqualTo("테스터");
	}

	@Test
	void playerWinDebitsThenPaysAndRecordsEverything() {
		long userId = newUser();
		script(PLAYER_WINS);

		var response = rounds.start(userId, request(BaccaratSide.PLAYER, 1_000, 0));

		assertThat(response.roundNo()).isEqualTo(1);
		assertThat(response.winner()).isEqualTo(BaccaratSide.PLAYER);
		assertThat(response.outcome()).isEqualTo(BetOutcome.WIN);
		assertThat(response.payout()).isEqualTo(2_000);
		assertThat(response.balanceAfter()).isEqualTo(11_000);
		assertThat(balance(userId)).isEqualTo(11_000);

		assertThat(jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list())
				.containsExactly("BET_DEBIT:-1000:9000", "SETTLEMENT:2000:11000");
		assertThat(jdbc.sql("SELECT status || ':' || outcome || ':' || payout_amount FROM bets WHERE id = (SELECT bet_id "
				+ "FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT')").param(userId).query(String.class)
				.single()).isEqualTo("SETTLED:WIN:2000");
		assertThat(jdbc.sql("SELECT status || ':' || version FROM game_rounds WHERE id = ?").param(response.roundId())
				.query(String.class).single()).isEqualTo("SETTLED:1");
		assertThat(jdbc.sql("""
				SELECT player_score || ':' || banker_score || ':' || winner || ':' || (player_cards->0->>'rank')
				FROM baccarat_results WHERE round_id = ?
				""").param(response.roundId()).query(String.class).single()).isEqualTo("9:7:PLAYER:NINE");
		assertThat(jdbc.sql("SELECT rules_snapshot->>'gameType' FROM game_rounds WHERE id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("BACCARAT");
	}

	@Test
	void bankerPaysIntegerOneNinetyFivePercent() {
		long userId = newUser();
		script(BANKER_WINS);

		var response = rounds.start(userId, request(BaccaratSide.BANKER, 100, 0));

		assertThat(response.payout()).isEqualTo(195);
		assertThat(balance(userId)).isEqualTo(10_095);
	}

	@Test
	void losingBetCreatesNoSettlementTransaction() {
		long userId = newUser();
		script(PLAYER_WINS);

		var response = rounds.start(userId, request(BaccaratSide.BANKER, 500, 0));

		assertThat(response.outcome()).isEqualTo(BetOutcome.LOSE);
		assertThat(response.payout()).isZero();
		assertThat(balance(userId)).isEqualTo(9_500);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isZero();
		assertThat(count("SELECT count(*) FROM bets b JOIN chip_transactions t ON t.bet_id = b.id "
				+ "WHERE t.user_id = ? AND b.payout_amount = 0 AND b.outcome = 'LOSE'", userId)).isEqualTo(1);
	}

	@Test
	void tieRefundsPlayerBetAsPushAndPaysTieNineTimes() {
		long userId = newUser();
		script(TIE);
		var push = rounds.start(userId, request(BaccaratSide.PLAYER, 1_000, 0));
		script(TIE);
		var tie = rounds.start(userId, request(BaccaratSide.TIE, 100, 1));

		assertThat(push.outcome()).isEqualTo(BetOutcome.PUSH);
		assertThat(push.payout()).isEqualTo(1_000);
		assertThat(push.balanceAfter()).isEqualTo(10_000);
		assertThat(tie.roundNo()).isEqualTo(2);
		assertThat(tie.payout()).isEqualTo(900);
		assertThat(balance(userId)).isEqualTo(10_800);
	}

	@Test
	void retrySameRequestReturnsStoredResultAndDebitsOnce() throws Exception {
		long userId = newUser();
		UUID requestId = UUID.randomUUID();
		String body = body(requestId, "PLAYER", 1_000, 0);

		String first = mvc.perform(post("/api/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		// 재전송 시점에는 판 번호가 이미 1이지만, 성공한 요청은 버전 때문에 거절하지 않는다.
		String second = mvc.perform(post("/api/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(jsonField(second, "roundId")).isEqualTo(jsonField(first, "roundId"));
		assertThat(jsonField(second, "balanceAfter")).isEqualTo(jsonField(first, "balanceAfter"));
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);

		mvc.perform(post("/api/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body(requestId, "BANKER", 1_000, 0)))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));

		mvc.perform(get("/api/requests/" + requestId).header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.actionType").value("BACCARAT_START"))
				.andExpect(jsonPath("$.response.roundId").value(Long.parseLong(jsonField(first, "roundId"))));
		mvc.perform(get("/api/requests/" + UUID.randomUUID()).header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isNotFound());
	}

	@Test
	void lookupWaitsForRequestStillBeingProcessed() throws Exception {
		long userId = newUser();
		UUID requestId = UUID.randomUUID();
		String url = System.getenv("TEST_DB_URL");
		ExecutorService pool = Executors.newSingleThreadExecutor();
		// 시작 요청이 사용자 행을 잠근 채 아직 커밋하지 않은 상황을 다른 연결로 재현한다.
		try (Connection writer = DriverManager.getConnection(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA,
				System.getenv("TEST_DB_USER"), System.getenv("TEST_DB_PASSWORD"))) {
			writer.setAutoCommit(false);
			try (Statement statement = writer.createStatement()) {
				statement.execute("SELECT id FROM users WHERE id = " + userId + " FOR UPDATE");
			}
			Future<Integer> lookup = pool.submit(() -> mvc.perform(get("/api/requests/" + requestId)
					.header(DevHeaderAuthenticationFilter.HEADER, userId)).andReturn().getResponse().getStatus());
			Thread.sleep(500);
			assertThat(lookup.isDone()).isFalse();

			try (Statement statement = writer.createStatement()) {
				statement.execute("INSERT INTO action_requests (user_id, request_id, action_type, request_hash, response_body) "
						+ "VALUES (" + userId + ", '" + requestId + "', 'BACCARAT_START', '" + "a".repeat(64) + "', '{}')");
			}
			writer.commit();
			assertThat(lookup.get(10, TimeUnit.SECONDS)).isEqualTo(200);
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	void insufficientBalanceChangesNothing() {
		long userId = newUser();
		setBalance(userId, 50);

		assertThatThrownBy(() -> rounds.start(userId, request(BaccaratSide.PLAYER, 100, 0)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));

		assertThat(balance(userId)).isEqualTo(50);
		assertThat(count("SELECT count(*) FROM action_requests WHERE user_id = ? AND action_type = 'BACCARAT_START'",
				userId)).isZero();
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND bet_id IS NOT NULL", userId))
				.isZero();
		assertThat(count("SELECT count(*) FROM game_rounds r JOIN session_players sp ON sp.session_id = r.session_id "
				+ "WHERE sp.user_id = ?", userId)).isZero();
	}

	@Test
	void staleExpectedRoundIsRejected() {
		long userId = newUser();

		assertThatThrownBy(() -> rounds.start(userId, request(BaccaratSide.PLAYER, 100, 3)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	@Test
	void failureMidRoundRollsBackEverything() {
		long userId = newUser();
		cards.next.add(() -> {
			throw new IllegalStateException("deal failed");
		});

		assertThatThrownBy(() -> rounds.start(userId, request(BaccaratSide.PLAYER, 1_000, 0)))
				.hasMessageContaining("deal failed");

		assertThat(balance(userId)).isEqualTo(10_000);
		assertThat(count("SELECT count(*) FROM action_requests WHERE user_id = ? AND action_type = 'BACCARAT_START'",
				userId)).isZero();
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ?", userId)).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM bets b JOIN session_players sp ON sp.id = b.session_player_id "
				+ "WHERE sp.user_id = ?", userId)).isZero();
		assertThat(count("SELECT count(*) FROM session_players WHERE user_id = ?", userId)).isZero();
	}

	@Test
	void concurrentRetriesOfOneRequestDebitOnce() throws Exception {
		long userId = newUser();
		var request = request(BaccaratSide.PLAYER, 1_000, 0);

		List<Object> results = runConcurrently(8, () -> rounds.start(userId, request).roundId());

		assertThat(results).allMatch(r -> r.equals(results.get(0)));
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
		assertThat(count("SELECT count(*) FROM action_requests WHERE user_id = ? AND action_type = 'BACCARAT_START'",
				userId)).isEqualTo(1);
	}

	@Test
	void concurrentNewRoundsForSameStateAcceptOnlyOne() throws Exception {
		long userId = newUser();

		List<Object> results = runConcurrently(8, () -> rounds.start(userId, request(BaccaratSide.BANKER, 1_000, 0)));

		assertThat(results.stream().filter(BaccaratRoundService.RoundResponse.class::isInstance)).hasSize(1);
		assertThat(results.stream().filter(r -> r instanceof ApiException e && e.code().equals("STALE_STATE")))
				.hasSize(7);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
		assertThat(count("SELECT count(*) FROM game_sessions s JOIN session_players sp ON sp.session_id = s.id "
				+ "WHERE sp.user_id = ?", userId)).isEqualTo(1);
	}

	@Test
	void concurrentTopUpsGrantOnlyOnceAndNeverGoNegative() throws Exception {
		long userId = newUser();
		setBalance(userId, 95);

		List<Object> results = runConcurrently(8, () -> chips.topUp(userId, UUID.randomUUID()));

		assertThat(results.stream().filter(ChipService.TopUpResponse.class::isInstance)).hasSize(1);
		assertThat(results.stream().filter(r -> r instanceof ApiException e && e.code().equals("TOP_UP_NOT_ALLOWED")))
				.hasSize(7);
		assertThat(balance(userId)).isEqualTo(10_095);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'TOP_UP' "
				+ "AND balance_after = 10095", userId)).isEqualTo(1);
	}

	@Test
	void topUpRequiresLowBalanceAndReplaysSameRequest() {
		long userId = newUser();
		assertThatThrownBy(() -> chips.topUp(userId, UUID.randomUUID()))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("TOP_UP_NOT_ALLOWED"));

		setBalance(userId, 99);
		UUID requestId = UUID.randomUUID();
		var first = chips.topUp(userId, requestId);
		var again = chips.topUp(userId, requestId);

		assertThat(again).isEqualTo(first);
		assertThat(first.balanceAfter()).isEqualTo(10_099);
		assertThat(balance(userId)).isEqualTo(10_099);
	}

	@Test
	void topUpIsLimitedToFourPerSeoulDay() {
		long userId = newUser();
		for (int left = ChipService.TOP_UP_DAILY_LIMIT - 1; left >= 0; left--) {
			setBalance(userId, 0);
			assertThat(chips.topUp(userId, UUID.randomUUID()).remainingToday()).isEqualTo(left);
		}
		setBalance(userId, 0);
		assertThatThrownBy(() -> chips.topUp(userId, UUID.randomUUID()))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("TOP_UP_DAILY_LIMIT"));

		// 어제(한국 시간) 충전한 것은 세지 않는다.
		jdbc.sql("UPDATE chip_transactions SET created_at = created_at - interval '1 day' WHERE user_id = ? AND type = 'TOP_UP'")
				.param(userId).update();
		assertThat(chips.topUp(userId, UUID.randomUUID()).remainingToday()).isEqualTo(ChipService.TOP_UP_DAILY_LIMIT - 1);
	}

	@Test
	void httpValidationAndIdentification() throws Exception {
		long userId = newUser();

		mvc.perform(post("/api/baccarat/rounds").contentType(MediaType.APPLICATION_JSON)
				.content(body(UUID.randomUUID(), "PLAYER", 100, 0)))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), "PLAYER", 150, 0)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_STAKE"));
		mvc.perform(post("/api/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), "DRAGON", 100, 0)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(get("/api/baccarat/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(10_000))
				.andExpect(jsonPath("$.lastRoundNo").value(0));
		mvc.perform(post("/api/dev/users").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"  \"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_NICKNAME"));
		mvc.perform(get("/api/chips/balance").header(DevHeaderAuthenticationFilter.HEADER, 999_999_999))
				.andExpect(status().isNotFound());
	}

	private long newUser() {
		return users.create("player").userId();
	}

	private void script(int... points) {
		cards.next.add(new FixedCards(points));
	}

	private static BaccaratRoundService.StartRoundRequest request(BaccaratSide target, long stake, int expectedRoundNo) {
		return new BaccaratRoundService.StartRoundRequest(UUID.randomUUID(), target, stake, expectedRoundNo);
	}

	private static String body(UUID requestId, String target, long stake, int expectedRoundNo) {
		return "{\"requestId\":\"" + requestId + "\",\"target\":\"" + target + "\",\"stake\":" + stake
				+ ",\"expectedRoundNo\":" + expectedRoundNo + "}";
	}

	private static String jsonField(String json, String field) {
		var matcher = java.util.regex.Pattern.compile("\"" + field + "\":(-?\\d+)").matcher(json);
		assertThat(matcher.find()).as(field).isTrue();
		return matcher.group(1);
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

	/** 같은 순간에 시작하도록 맞춘 뒤 결과 또는 예외를 모은다. */
	private static List<Object> runConcurrently(int threads, Callable<Object> task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		try {
			List<Future<Object>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					go.await();
					try {
						return task.call();
					} catch (ApiException e) {
						return e;
					}
				}));
			}
			ready.await();
			go.countDown();
			List<Object> results = new ArrayList<>();
			for (Future<Object> future : futures) {
				results.add(future.get());
			}
			return results;
		} finally {
			pool.shutdownNow();
		}
	}
}
