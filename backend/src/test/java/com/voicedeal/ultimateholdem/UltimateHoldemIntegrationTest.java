package com.voicedeal.ultimateholdem;

import static com.voicedeal.poker.TestCards.cards;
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

import com.voicedeal.card.Card;
import com.voicedeal.chip.ChipService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.Action;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.Phase;
import com.voicedeal.ultimateholdem.UltimateHoldemService.ActionRequest;
import com.voicedeal.ultimateholdem.UltimateHoldemService.DealRequest;
import com.voicedeal.ultimateholdem.UltimateHoldemService.RoundView;
import com.voicedeal.shop.ShopService;
import com.voicedeal.user.UserService;

/**
 * 얼티밋 홀덤 판·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class UltimateHoldemIntegrationTest {

	private static final String SCHEMA = "vd_uth_" + UUID.randomUUID().toString().replace("-", "");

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

	/** 다음 판들의 덱 앞부분(플레이어·딜러·플레이어·딜러·보드 5장 순서). 비어 있으면 실제로 섞은 덱을 쓴다. */
	static class ScriptedDecks extends UltimateHoldemDeckFactory {

		final Deque<List<Card>> next = new ArrayDeque<>();

		@Override
		public synchronized List<Card> newDeck() {
			List<Card> top = next.poll();
			if (top == null) {
				return super.newDeck();
			}
			List<Card> deck = new ArrayList<>(top);
			super.newDeck().stream().filter(card -> !deck.contains(card)).forEach(deck::add);
			return deck;
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedDecks scriptedDecks() {
			return new ScriptedDecks();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	UltimateHoldemService holdem;

	@Autowired
	ScriptedDecks decks;

	@Autowired
	ChipService chips;

	@Autowired
	ShopService shop;

	@BeforeEach
	void clearScript() {
		decks.next.clear();
	}

	/** 플레이어 AH 9H, 딜러 KD KC, 보드 2H 5H JH 3S 8D(플레이어 플러시). */
	private void flushDeck() {
		decks.next.add(cards("AH KD 9H KC 2H 5H JH 3S 8D"));
	}

	@Test
	void checkToRiverThenPlayPaysEveryBetAndHidesDealerUntilSettled() {
		long userId = newUser();
		flushDeck();

		RoundView dealt = holdem.deal(userId, deal(0, 200, 100));
		assertThat(dealt.phase()).isEqualTo(Phase.PREFLOP);
		assertThat(dealt.playerCards()).isEqualTo(cards("AH 9H"));
		assertThat(dealt.board()).isEmpty();
		assertThat(dealt.dealerCards()).isEmpty();
		assertThat(dealt.allowedActions()).containsExactly(Action.PLAY_4X, Action.PLAY_3X, Action.CHECK);
		assertThat(dealt.balanceAfter()).isEqualTo(9_500);

		RoundView flop = holdem.act(userId, dealt.roundId(), act(Action.CHECK, 0));
		assertThat(flop.phase()).isEqualTo(Phase.FLOP);
		assertThat(flop.board()).isEqualTo(cards("2H 5H JH"));
		assertThat(flop.dealerCards()).isEmpty();
		RoundView river = holdem.act(userId, dealt.roundId(), act(Action.CHECK, 1));
		assertThat(river.phase()).isEqualTo(Phase.RIVER);
		assertThat(river.board()).hasSize(5);
		assertThat(river.allowedActions()).containsExactly(Action.PLAY_1X, Action.FOLD);

		RoundView done = holdem.act(userId, dealt.roundId(), act(Action.PLAY_1X, 2));
		assertThat(done.phase()).isEqualTo(Phase.SETTLED);
		assertThat(done.dealerCards()).isEqualTo(cards("KD KC"));
		assertThat(done.winner()).isEqualTo(1);
		// 앤티 400 + 블라인드(플러시 3:2) 500 + 플레이 400 + 트립스(플러시 7:1) 800
		assertThat(done.totalPayout()).isEqualTo(2_100);
		assertThat(balance(userId)).isEqualTo(10_000 - 700 + 2_100);
		assertThat(jdbc.sql("""
				SELECT target || ':' || stake_amount || ':' || outcome || ':' || payout_amount FROM bets
				WHERE round_id = ? ORDER BY id
				""").param(done.roundId()).query(String.class).list())
				.containsExactly("UTH_ANTE:200:WIN:400", "UTH_BLIND:200:WIN:500", "UTH_TRIPS:100:WIN:800",
						"UTH_PLAY:200:WIN:400");
		assertThat(jdbc.sql("SELECT status || ':' || (rules_snapshot->>'gameType') FROM game_rounds WHERE id = ?")
				.param(done.roundId()).query(String.class).single()).isEqualTo("SETTLED:ULTIMATE_HOLDEM");
	}

	@Test
	void preflopFourTimesSettlesImmediately() {
		long userId = newUser();
		flushDeck();
		RoundView dealt = holdem.deal(userId, deal(0, 500, 0));
		RoundView done = holdem.act(userId, dealt.roundId(), act(Action.PLAY_4X, 0));
		assertThat(done.phase()).isEqualTo(Phase.SETTLED);
		assertThat(done.play()).isEqualTo(2_000);
		assertThat(done.board()).hasSize(5);
		// 앤티 1,000 + 블라인드 1,250 + 플레이 4,000
		assertThat(done.totalPayout()).isEqualTo(6_250);
		assertThat(balance(userId)).isEqualTo(10_000 - 3_000 + 6_250);
	}

	@Test
	void foldLosesAnteAndBlindWithoutSettlementTransaction() {
		long userId = newUser();
		decks.next.add(cards("2C KD 7D KC 9S JH 4H 3S AD"));
		RoundView dealt = holdem.deal(userId, deal(0, 100, 0));
		holdem.act(userId, dealt.roundId(), act(Action.CHECK, 0));
		holdem.act(userId, dealt.roundId(), act(Action.CHECK, 1));
		RoundView folded = holdem.act(userId, dealt.roundId(), act(Action.FOLD, 2));
		assertThat(folded.folded()).isTrue();
		assertThat(folded.totalPayout()).isZero();
		assertThat(balance(userId)).isEqualTo(9_800);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isZero();
	}

	@Test
	void rulesBlockWrongPhaseStaleVersionAndPoorBalance() {
		long userId = newUser();
		RoundView dealt = holdem.deal(userId, deal(0, 100, 0));
		assertThatThrownBy(() -> holdem.act(userId, dealt.roundId(), act(Action.PLAY_1X, 0)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INVALID_ACTION"));
		assertThatThrownBy(() -> holdem.act(userId, dealt.roundId(), act(Action.CHECK, 5)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		assertThatThrownBy(() -> holdem.deal(userId, deal(1, 100, 0)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("ROUND_IN_PROGRESS"));
		// 남은 잔액보다 큰 플레이는 막고, 할 수 있는 행동 목록에서도 뺀다.
		setBalance(userId, 300);
		assertThatThrownBy(() -> holdem.act(userId, dealt.roundId(), act(Action.PLAY_4X, 0)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));
		assertThat(holdem.state(userId).round().allowedActions()).containsExactly(Action.PLAY_3X, Action.CHECK);

		long poor = newUser();
		setBalance(poor, 299);
		assertThatThrownBy(() -> holdem.deal(poor, deal(0, 100, 0)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));
	}

	@Test
	void retrySameActionReturnsStoredResultAndIdleRoundFolds() throws Exception {
		long userId = newUser();
		flushDeck();
		RoundView dealt = holdem.deal(userId, deal(0, 100, 100));
		UUID requestId = UUID.randomUUID();
		String body = "{\"requestId\":\"" + requestId + "\",\"action\":\"CHECK\",\"expectedVersion\":0}";
		String first = mvc.perform(post("/api/ultimate-holdem/rounds/" + dealt.roundId() + "/actions")
				.header(DevHeaderAuthenticationFilter.HEADER, userId).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String second = mvc.perform(post("/api/ultimate-holdem/rounds/" + dealt.roundId() + "/actions")
				.header(DevHeaderAuthenticationFilter.HEADER, userId).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(second).isEqualTo(first);

		mvc.perform(get("/api/ultimate-holdem/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.round.phase").value("FLOP"))
				.andExpect(jsonPath("$.round.board.length()").value(3))
				.andExpect(jsonPath("$.round.dealerCards.length()").value(0))
				.andExpect(jsonPath("$.round.playerHand").value("FLUSH"));

		// 3시간 넘게 지난 판은 다음 조회 때 폴드로 정산한다(앤티·블라인드를 잃고 트립스 플러시 7:1은 받는다).
		jdbc.sql("UPDATE ultimate_holdem_rounds SET last_action_at = now() - interval '4 hours' WHERE round_id = ?")
				.param(dealt.roundId()).update();
		var state = holdem.state(userId);
		assertThat(state.round().phase()).isEqualTo(Phase.SETTLED);
		assertThat(state.round().folded()).isTrue();
		assertThat(state.round().totalPayout()).isEqualTo(800);
		assertThat(balance(userId)).isEqualTo(10_000 - 300 + 800);
	}

	@Test
	void idleRoundDoesNotBlockTopUpOrShop() {
		long userId = newUser();
		flushDeck();
		RoundView dealt = holdem.deal(userId, deal(0, 100, 0));
		setBalance(userId, 50);
		// 방치된 판은 충전 앞에서 폴드로 정산되고, 진행 중인 게임이 없어졌으므로 충전된다.
		jdbc.sql("UPDATE ultimate_holdem_rounds SET last_action_at = now() - interval '4 hours' WHERE round_id = ?")
				.param(dealt.roundId()).update();
		assertThat(chips.topUp(userId, UUID.randomUUID()).balanceAfter()).isEqualTo(50 + ChipService.TOP_UP_AMOUNT);

		setBalance(userId, 50_000);
		RoundView next = holdem.deal(userId, deal(1, 100, 0));
		jdbc.sql("UPDATE ultimate_holdem_rounds SET last_action_at = now() - interval '4 hours' WHERE round_id = ?")
				.param(next.roundId()).update();
		assertThat(shop.buy(userId, "BACK_NEON", UUID.randomUUID()).balanceAfter())
				.isEqualTo(50_000 - 200 - neonPrice());
	}

	@Test
	void httpValidation() throws Exception {
		long userId = newUser();
		mvc.perform(post("/api/ultimate-holdem/rounds").contentType(MediaType.APPLICATION_JSON)
				.content(dealBody(100, 0))).andExpect(status().isUnauthorized());
		for (String bad : new String[] { dealBody(50, 0), dealBody(1_650, 0), dealBody(100, 150), dealBody(100, 1_150) }) {
			mvc.perform(post("/api/ultimate-holdem/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
					.contentType(MediaType.APPLICATION_JSON).content(bad))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_STAKE"));
		}
		mvc.perform(get("/api/ultimate-holdem/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(10_000))
				.andExpect(jsonPath("$.round").doesNotExist());
	}

	private static String dealBody(long ante, long trips) {
		return "{\"requestId\":\"" + UUID.randomUUID() + "\",\"ante\":" + ante + ",\"trips\":" + trips
				+ ",\"expectedRoundNo\":0}";
	}

	private long newUser() {
		return users.create("holdem").userId();
	}

	private static DealRequest deal(int expectedRoundNo, long ante, long trips) {
		return new DealRequest(UUID.randomUUID(), ante, trips, expectedRoundNo);
	}

	private static ActionRequest act(Action action, long expectedVersion) {
		return new ActionRequest(UUID.randomUUID(), action, expectedVersion);
	}

	private long balance(long userId) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = ?").param(userId).query(Long.class).single();
	}

	private long neonPrice() {
		return jdbc.sql("SELECT price FROM shop_items WHERE id = 'BACK_NEON'").query(Long.class).single();
	}

	private void setBalance(long userId, long balance) {
		jdbc.sql("UPDATE users SET chip_balance = ? WHERE id = ?").param(balance).param(userId).update();
	}

	private long count(String sql, long userId) {
		return jdbc.sql(sql).param(userId).query(Long.class).single();
	}
}
