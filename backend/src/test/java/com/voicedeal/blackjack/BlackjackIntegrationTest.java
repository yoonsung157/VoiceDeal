package com.voicedeal.blackjack;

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
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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

import com.voicedeal.blackjack.BlackjackRound.Phase;
import com.voicedeal.blackjack.BlackjackService.ActionRequest;
import com.voicedeal.blackjack.BlackjackService.RoundView;
import com.voicedeal.blackjack.BlackjackService.StartRequest;
import com.voicedeal.card.Card;
import com.voicedeal.chip.ChipService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.user.UserService;

/**
 * 블랙잭 API·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 * 카드는 플레이어 → 딜러 업카드 → 플레이어 → 딜러 홀카드 → 이후 받는 순서로 적는다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class BlackjackIntegrationTest {

	private static final String SCHEMA = "vd_bj_" + UUID.randomUUID().toString().replace("-", "");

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

	/** 다음 판의 앞쪽 카드 순서. 딜러가 더 받을 수 있도록 뒤에는 실제 셔플을 붙인다. */
	static class ScriptedShoes extends BlackjackShoeFactory {

		final Deque<List<Card>> next = new ArrayDeque<>();

		@Override
		public synchronized List<Card> newShoe() {
			List<Card> shoe = new ArrayList<>();
			List<Card> scripted = next.poll();
			if (scripted != null) {
				shoe.addAll(scripted);
			}
			shoe.addAll(super.newShoe());
			return shoe;
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedShoes scriptedShoes() {
			return new ScriptedShoes();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	ChipService chips;

	@Autowired
	BlackjackService blackjack;

	@Autowired
	ScriptedShoes shoes;

	@BeforeEach
	void clearScript() {
		shoes.next.clear();
	}

	@Test
	void startDebitsMainBetAndHidesHoleCard() {
		long userId = newUser();
		script("10 9 7 8");

		RoundView round = blackjack.start(userId, start(1_000, 0));

		assertThat(round.phase()).isEqualTo(Phase.PLAYER_TURN);
		assertThat(round.roundNo()).isEqualTo(1);
		assertThat(round.version()).isZero();
		assertThat(round.holeHidden()).isTrue();
		assertThat(round.dealerCards()).containsExactly(Deck.card("9"));
		assertThat(round.dealerTotal()).isEqualTo(9);
		assertThat(round.allowedActions()).contains(BlackjackAction.HIT, BlackjackAction.STAND, BlackjackAction.DOUBLE);
		assertThat(round.balanceAfter()).isEqualTo(9_000);
		assertThat(balance(userId)).isEqualTo(9_000);
		assertThat(betRows(userId)).containsExactly("HAND_1:1000:ACCEPTED");
		// 서버 상태에는 홀카드와 남은 카드가 있다.
		assertThat(jdbc.sql("SELECT jsonb_array_length(state->'shoe') FROM blackjack_rounds WHERE round_id = ?")
				.param(round.roundId()).query(Integer.class).single()).isEqualTo(312 + 4 - 4);
		assertThat(jdbc.sql("SELECT rules_snapshot->>'gameType' FROM game_rounds WHERE id = ?").param(round.roundId())
				.query(String.class).single()).isEqualTo("BLACKJACK");
	}

	@Test
	void standSettlesPushAndReturnsStake() {
		long userId = newUser();
		script("10 9 7 8");
		RoundView started = blackjack.start(userId, start(1_000, 0));

		RoundView done = blackjack.act(userId, started.roundId(), action(BlackjackAction.STAND, 0));

		assertThat(done.phase()).isEqualTo(Phase.SETTLED);
		assertThat(done.version()).isEqualTo(1);
		assertThat(done.holeHidden()).isFalse();
		assertThat(done.dealerCards()).hasSize(2);
		assertThat(done.hands().get(0).outcome()).isEqualTo(HandOutcome.PUSH);
		assertThat(done.totalPayout()).isEqualTo(1_000);
		assertThat(balance(userId)).isEqualTo(10_000);
		assertThat(transactionRows(userId)).containsExactly("BET_DEBIT:-1000:9000", "SETTLEMENT:1000:10000");
		assertThat(betRows(userId)).containsExactly("HAND_1:1000:SETTLED:PUSH:1000");
		assertThat(jdbc.sql("SELECT status || ':' || version FROM game_rounds WHERE id = ?").param(done.roundId())
				.query(String.class).single()).isEqualTo("SETTLED:1");
	}

	@Test
	void naturalBlackjackSettlesOnStartAtThreeToTwo() {
		long userId = newUser();
		script("A 9 K 7");

		RoundView round = blackjack.start(userId, start(100, 0));

		assertThat(round.phase()).isEqualTo(Phase.SETTLED);
		assertThat(round.version()).isEqualTo(1);
		assertThat(round.hands().get(0).blackjack()).isTrue();
		assertThat(balance(userId)).isEqualTo(10_150);
		assertThat(betRows(userId)).containsExactly("HAND_1:100:SETTLED:WIN:250");
	}

	@Test
	void splitAndDoubleCreateSeparateBetsAndSettleEach() {
		// 첫 손 8+3에 더블해 10을 받아 21, 둘째 손 8+K=18, 딜러 9+7=16에서 6을 받아 버스트.
		long userId = newUser();
		script("8 9 8 7 3 10 K 6");
		RoundView round = blackjack.start(userId, start(100, 0));

		round = blackjack.act(userId, round.roundId(), action(BlackjackAction.SPLIT, round.version()));
		assertThat(round.hands()).hasSize(2);
		assertThat(balance(userId)).isEqualTo(9_800);
		round = blackjack.act(userId, round.roundId(), action(BlackjackAction.DOUBLE, round.version()));
		assertThat(round.activeHand()).isEqualTo(1);
		assertThat(balance(userId)).isEqualTo(9_700);
		round = blackjack.act(userId, round.roundId(), action(BlackjackAction.STAND, round.version()));

		assertThat(round.phase()).isEqualTo(Phase.SETTLED);
		assertThat(round.version()).isEqualTo(3);
		assertThat(round.totalStake()).isEqualTo(300);
		assertThat(round.totalPayout()).isEqualTo(600);
		assertThat(balance(userId)).isEqualTo(10_300);
		assertThat(betRows(userId)).containsExactly("HAND_1:100:SETTLED:WIN:200", "HAND_2:100:SETTLED:WIN:200",
				"DOUBLE_1:100:SETTLED:WIN:200");
		assertThat(transactionRows(userId)).containsExactly("BET_DEBIT:-100:9900", "BET_DEBIT:-100:9800",
				"BET_DEBIT:-100:9700", "SETTLEMENT:200:9900", "SETTLEMENT:200:10100", "SETTLEMENT:200:10300");
	}

	@Test
	void insurancePaysTwoToOneWhenDealerHasBlackjack() {
		long userId = newUser();
		script("9 A 9 K");
		RoundView round = blackjack.start(userId, start(200, 0));
		assertThat(round.phase()).isEqualTo(Phase.INSURANCE);
		assertThat(round.dealerCards()).containsExactly(Deck.card("A"));

		round = blackjack.act(userId, round.roundId(), action(BlackjackAction.INSURE, 0));

		assertThat(round.phase()).isEqualTo(Phase.SETTLED);
		assertThat(round.insuranceStake()).isEqualTo(100);
		assertThat(balance(userId)).isEqualTo(10_000);
		assertThat(betRows(userId)).containsExactly("HAND_1:200:SETTLED:LOSE:0", "INSURANCE:100:SETTLED:WIN:300");
	}

	@Test
	void insuranceOfHalfUnitIsLostWithoutDealerBlackjack() {
		long userId = newUser();
		script("10 A 9 7");
		RoundView round = blackjack.start(userId, start(300, 0));

		round = blackjack.act(userId, round.roundId(), action(BlackjackAction.INSURE, 0));
		assertThat(round.phase()).isEqualTo(Phase.PLAYER_TURN);
		assertThat(balance(userId)).isEqualTo(9_550);
		round = blackjack.act(userId, round.roundId(), action(BlackjackAction.STAND, round.version()));

		assertThat(balance(userId)).isEqualTo(10_150);
		assertThat(betRows(userId)).containsExactly("HAND_1:300:SETTLED:WIN:600", "INSURANCE:150:SETTLED:LOSE:0");
	}

	@Test
	void replayedActionReturnsSameResultAndConflictingBodyIsRejected() {
		long userId = newUser();
		script("10 9 6 8 5");
		RoundView round = blackjack.start(userId, start(100, 0));
		ActionRequest hit = action(BlackjackAction.HIT, 0);

		RoundView first = blackjack.act(userId, round.roundId(), hit);
		RoundView again = blackjack.act(userId, round.roundId(), hit);

		assertThat(again).isEqualTo(first);
		assertThat(first.hands().get(0).total()).isEqualTo(21);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isEqualTo(1);
		assertThatThrownBy(() -> blackjack.act(userId, round.roundId(),
				new ActionRequest(hit.requestId(), BlackjackAction.STAND, 0L)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("REQUEST_CONFLICT"));
	}

	@Test
	void staleVersionFinishedRoundAndDisallowedActionsChangeNothing() {
		long userId = newUser();
		script("2 9 3 8 4");
		RoundView round = blackjack.start(userId, start(100, 0));

		assertCode(() -> blackjack.act(userId, round.roundId(), action(BlackjackAction.HIT, 5)), "STALE_STATE");
		assertCode(() -> blackjack.act(userId, round.roundId(), action(BlackjackAction.SPLIT, 0)), "ACTION_NOT_ALLOWED");
		assertCode(() -> blackjack.act(userId, round.roundId(), action(BlackjackAction.INSURE, 0)), "ACTION_NOT_ALLOWED");
		RoundView hit = blackjack.act(userId, round.roundId(), action(BlackjackAction.HIT, 0));
		assertCode(() -> blackjack.act(userId, round.roundId(), action(BlackjackAction.DOUBLE, hit.version())),
				"ACTION_NOT_ALLOWED");
		assertThat(betRows(userId)).containsExactly("HAND_1:100:ACCEPTED");
		assertThat(balance(userId)).isEqualTo(9_900);

		RoundView done = blackjack.act(userId, round.roundId(), action(BlackjackAction.STAND, hit.version()));
		assertCode(() -> blackjack.act(userId, round.roundId(), action(BlackjackAction.HIT, done.version())),
				"ROUND_FINISHED");
	}

	@Test
	void extraBetNeedsBalanceAndLeavesRoundUntouched() {
		long userId = newUser();
		script("5 9 6 8 10");
		RoundView round = blackjack.start(userId, start(1_000, 0));
		setBalance(userId, 500);

		assertCode(() -> blackjack.act(userId, round.roundId(), action(BlackjackAction.DOUBLE, 0)), "INSUFFICIENT_BALANCE");

		assertThat(balance(userId)).isEqualTo(500);
		assertThat(betRows(userId)).containsExactly("HAND_1:1000:ACCEPTED");
		assertThat(jdbc.sql("SELECT version FROM game_rounds WHERE id = ?").param(round.roundId()).query(Long.class)
				.single()).isZero();
	}

	@Test
	void newRoundAndTopUpWaitForRoundInProgress() {
		long userId = newUser();
		script("10 9 7 8");
		RoundView round = blackjack.start(userId, start(100, 0));

		assertCode(() -> blackjack.start(userId, start(100, 1)), "ROUND_IN_PROGRESS");
		setBalance(userId, 50);
		assertCode(() -> chips.topUp(userId, UUID.randomUUID()), "TOP_UP_NOT_ALLOWED");

		setBalance(userId, 9_900);
		blackjack.act(userId, round.roundId(), action(BlackjackAction.STAND, 0));
		script("10 9 9 8");
		assertCode(() -> blackjack.start(userId, start(100, 0)), "STALE_STATE");
		assertThat(blackjack.start(userId, start(100, 1)).roundNo()).isEqualTo(2);
	}

	@Test
	void roundIdleForThreeHoursIsStoodAndSettledOnState() {
		long userId = newUser();
		script("10 9 7 8");
		RoundView round = blackjack.start(userId, start(100, 0));
		idleFor(round.roundId(), "2 hours 59 minutes");
		assertThat(blackjack.state(userId).round().phase()).isEqualTo(Phase.PLAYER_TURN);

		idleFor(round.roundId(), "3 hours 1 minute");
		RoundView closed = blackjack.state(userId).round();

		assertThat(closed.phase()).isEqualTo(Phase.SETTLED);
		assertThat(closed.version()).isEqualTo(1);
		assertThat(closed.hands().get(0).outcome()).isEqualTo(HandOutcome.PUSH);
		assertThat(balance(userId)).isEqualTo(10_000);
		assertThat(betRows(userId)).containsExactly("HAND_1:100:SETTLED:PUSH:100");
		assertThat(count("SELECT count(*) FROM action_requests WHERE user_id = ? AND action_type = 'BLACKJACK_TIMEOUT'",
				userId)).isEqualTo(1);
		assertThat(jdbc.sql("SELECT jsonb_array_length(state->'shoe') FROM blackjack_rounds WHERE round_id = ?")
				.param(round.roundId()).query(Integer.class).single()).isZero();
		// 이미 끝낸 판은 다시 정산하지 않는다.
		blackjack.state(userId);
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	@Test
	void idleInsuranceIsDeclinedAndTopUpIsUnblocked() {
		long userId = newUser();
		script("9 A 9 K");
		RoundView round = blackjack.start(userId, start(200, 0));
		setBalance(userId, 0);
		idleFor(round.roundId(), "4 hours");

		assertThat(chips.topUp(userId, UUID.randomUUID()).balanceAfter()).isEqualTo(10_000);
		assertThat(betRows(userId)).containsExactly("HAND_1:200:SETTLED:LOSE:0");
	}

	@Test
	void actionAfterIdleTimeIsStillPlayedNormally() {
		long userId = newUser();
		script("10 9 9 8");
		RoundView round = blackjack.start(userId, start(100, 0));
		idleFor(round.roundId(), "4 hours");

		RoundView stood = blackjack.act(userId, round.roundId(), action(BlackjackAction.STAND, 0));

		assertThat(stood.hands().get(0).outcome()).isEqualTo(HandOutcome.WIN);
		assertThat(count("SELECT count(*) FROM action_requests WHERE user_id = ? AND action_type = 'BLACKJACK_TIMEOUT'",
				userId)).isZero();
	}

	@Test
	void otherUsersRoundIsNotFound() {
		long owner = newUser();
		long other = newUser();
		script("10 9 7 8");
		RoundView round = blackjack.start(owner, start(100, 0));

		assertCode(() -> blackjack.act(other, round.roundId(), action(BlackjackAction.STAND, 0)), "ROUND_NOT_FOUND");
		script("10 9 7 8");
		blackjack.start(other, start(100, 0));
		assertCode(() -> blackjack.act(other, round.roundId(), action(BlackjackAction.STAND, 0)), "ROUND_NOT_FOUND");
	}

	@Test
	void concurrentActionsOnSameVersionApplyOnce() throws Exception {
		long userId = newUser();
		script("2 9 3 8 4");
		RoundView round = blackjack.start(userId, start(100, 0));

		List<Object> results = runConcurrently(8,
				() -> blackjack.act(userId, round.roundId(), action(BlackjackAction.HIT, 0)));

		assertThat(results).filteredOn(RoundView.class::isInstance).hasSize(1);
		assertThat(results).filteredOn(ApiException.class::isInstance)
				.allSatisfy(e -> assertThat(((ApiException) e).code()).isEqualTo("STALE_STATE")).hasSize(7);
		assertThat(jdbc.sql("SELECT version FROM game_rounds WHERE id = ?").param(round.roundId()).query(Long.class)
				.single()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT jsonb_array_length(state->'round'->'hands'->0->'cards') FROM blackjack_rounds "
				+ "WHERE round_id = ?").param(round.roundId()).query(Integer.class).single()).isEqualTo(3);
	}

	@Test
	void httpStateRestoresRoundInProgressWithoutHiddenCards() throws Exception {
		long userId = newUser();
		script("10 9 7 8");
		String body = "{\"requestId\":\"" + UUID.randomUUID() + "\",\"stake\":500,\"expectedRoundNo\":0}";
		String started = mvc.perform(post("/api/blackjack/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.dealerCards.length()").value(1))
				.andExpect(jsonPath("$.holeHidden").value(true))
				.andReturn().getResponse().getContentAsString();
		assertThat(started).doesNotContain("shoe").doesNotContain("EIGHT");

		mvc.perform(get("/api/blackjack/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(9_500))
				.andExpect(jsonPath("$.lastRoundNo").value(1))
				.andExpect(jsonPath("$.round.phase").value("PLAYER_TURN"))
				.andExpect(jsonPath("$.round.dealerCards.length()").value(1))
				.andExpect(jsonPath("$.round.hands[0].total").value(17));

		mvc.perform(post("/api/blackjack/rounds/999999/actions").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"action\":\"STAND\",\"expectedVersion\":0}"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROUND_NOT_FOUND"));
		mvc.perform(post("/api/blackjack/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"stake\":150,\"expectedRoundNo\":1}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_STAKE"));
	}

	// Fixtures

	private void script(String ranks) {
		shoes.next.add(Arrays.stream(ranks.split(" ")).map(Deck::card).toList());
	}

	private static StartRequest start(long stake, int expectedRoundNo) {
		return new StartRequest(UUID.randomUUID(), stake, expectedRoundNo);
	}

	private static ActionRequest action(BlackjackAction action, long expectedVersion) {
		return new ActionRequest(UUID.randomUUID(), action, expectedVersion);
	}

	private long newUser() {
		return users.create("블랙잭").userId();
	}

	private List<String> betRows(long userId) {
		return jdbc.sql("""
				SELECT b.target || ':' || b.stake_amount || ':' || b.status
					|| COALESCE(':' || b.outcome || ':' || b.payout_amount, '')
				FROM bets b JOIN session_players sp ON sp.id = b.session_player_id
				WHERE sp.user_id = ? ORDER BY b.id
				""").param(userId).query(String.class).list();
	}

	private List<String> transactionRows(long userId) {
		return jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list();
	}

	private static void assertCode(Runnable action, String code) {
		assertThatThrownBy(action::run)
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(code));
	}

	private long balance(long userId) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = ?").param(userId).query(Long.class).single();
	}

	private void setBalance(long userId, long balance) {
		jdbc.sql("UPDATE users SET chip_balance = ? WHERE id = ?").param(balance).param(userId).update();
	}

	private void idleFor(long roundId, String interval) {
		jdbc.sql("UPDATE blackjack_rounds SET last_action_at = now() - CAST(? AS interval) WHERE round_id = ?")
				.param(interval).param(roundId).update();
	}

	private long count(String sql, long userId) {
		return jdbc.sql(sql).param(userId).query(Long.class).single();
	}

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
