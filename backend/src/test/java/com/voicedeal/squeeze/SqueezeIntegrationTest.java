package com.voicedeal.squeeze;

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

import com.voicedeal.baccarat.BaccaratSide;
import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.card.CardStack;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.dragontiger.DragonTigerGame;
import com.voicedeal.dragontiger.DragonTigerSpot;
import com.voicedeal.user.UserService;

/**
 * 바카라(스퀴즈)·드래곤타이거(스퀴즈) 판·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class SqueezeIntegrationTest {

	private static final String SCHEMA = "vd_sq_" + UUID.randomUUID().toString().replace("-", "");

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

	/** 다음 판들의 카드 순서. 비어 있으면 실제로 섞는다. */
	static class ScriptedDeck extends SqueezeDeck {

		final Deque<List<Card>> next = new ArrayDeque<>();

		@Override
		public synchronized CardSource shuffle() {
			List<Card> scripted = next.poll();
			return scripted != null ? new CardStack(scripted) : super.shuffle();
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedDeck scriptedDeck() {
			return new ScriptedDeck();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	SqueezeService squeeze;

	@Autowired
	ScriptedDeck deck;

	@BeforeEach
	void clearScript() {
		deck.next.clear();
	}

	private static Card c(Rank rank, Suit suit) {
		return new Card(suit, rank);
	}

	@Test
	void baccaratWinDebitsPaysAndSqueezesOwnLastCard() {
		long userId = newUser();
		// 플레이어 9·9(8, 내추럴), 뱅커 2·3(5) → 플레이어 승.
		deck.next.add(List.of(c(Rank.NINE, Suit.SPADES), c(Rank.TWO, Suit.HEARTS), c(Rank.NINE, Suit.HEARTS),
				c(Rank.THREE, Suit.CLUBS)));

		var response = squeeze.baccarat(userId, baccarat(0, BaccaratSide.PLAYER, 1_000));

		assertThat(response.winner()).isEqualTo(BaccaratSide.PLAYER);
		assertThat(response.outcome()).isEqualTo("WIN");
		assertThat(response.payout()).isEqualTo(2_000);
		assertThat(response.balanceAfter()).isEqualTo(11_000);
		assertThat(response.squeeze()).isEqualTo(new SqueezeCard.Target("PLAYER", 1));
		assertThat(balance(userId)).isEqualTo(11_000);
		assertThat(transactions(userId)).containsExactly("BET_DEBIT:-1000:9000", "SETTLEMENT:2000:11000");
		assertThat(jdbc.sql("SELECT target || ':' || status || ':' || outcome || ':' || payout_amount FROM bets WHERE round_id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("PLAYER:SETTLED:WIN:2000");
		assertThat(jdbc.sql("SELECT player_score || ',' || banker_score || ',' || winner FROM baccarat_results WHERE round_id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("8,5,PLAYER");
		assertThat(jdbc.sql("""
				SELECT s.game_type || ':' || r.status || ':' || (r.rules_snapshot->>'table') FROM game_rounds r
				JOIN game_sessions s ON s.id = r.session_id WHERE r.id = ?
				""").param(response.roundId()).query(String.class).single()).isEqualTo("BACCARAT_SQUEEZE:SETTLED:SOLO");
	}

	@Test
	void baccaratTieBetSqueezesTheLastDealtCard() {
		long userId = newUser();
		// 플레이어 2·3(5) → A 받아 6, 뱅커 10·K(0) → 6 받아 6 → 타이.
		deck.next.add(List.of(c(Rank.TWO, Suit.SPADES), c(Rank.TEN, Suit.HEARTS), c(Rank.THREE, Suit.HEARTS),
				c(Rank.KING, Suit.CLUBS), c(Rank.ACE, Suit.DIAMONDS), c(Rank.SIX, Suit.SPADES)));

		var response = squeeze.baccarat(userId, baccarat(0, BaccaratSide.TIE, 100));

		assertThat(response.winner()).isEqualTo(BaccaratSide.TIE);
		assertThat(response.payout()).isEqualTo(900);
		assertThat(response.squeeze()).isEqualTo(new SqueezeCard.Target("BANKER", 2));
		assertThat(balance(userId)).isEqualTo(10_800);
	}

	@Test
	void dragonTigerSettlesEverySpotAndSqueezesBiggerSide() {
		long userId = newUser();
		deck.next.add(List.of(c(Rank.KING, Suit.SPADES), c(Rank.FIVE, Suit.HEARTS)));

		var response = squeeze.dragonTiger(userId, dragonTiger(0, new SqueezeService.SpotBet(DragonTigerSpot.TIE, 100L),
				new SqueezeService.SpotBet(DragonTigerSpot.DRAGON, 1_000L)));

		assertThat(response.winner()).isEqualTo(DragonTigerGame.Winner.DRAGON);
		assertThat(response.totalStake()).isEqualTo(1_100);
		assertThat(response.totalPayout()).isEqualTo(2_000);
		assertThat(response.balanceAfter()).isEqualTo(10_900);
		assertThat(response.squeeze()).isEqualTo(new SqueezeCard.Target("DRAGON", 0));
		assertThat(transactions(userId)).containsExactly("BET_DEBIT:-100:9900", "BET_DEBIT:-1000:8900",
				"SETTLEMENT:2000:10900");
		assertThat(jdbc.sql("SELECT dragon_rank || ',' || tiger_rank || ',' || winner FROM dragon_tiger_results WHERE round_id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("13,5,DRAGON");
	}

	@Test
	void dragonTigerTieReturnsHalfAndSqueezesTigerWhenItIsBigger() {
		long userId = newUser();
		deck.next.add(List.of(c(Rank.SEVEN, Suit.SPADES), c(Rank.SEVEN, Suit.HEARTS)));

		var response = squeeze.dragonTiger(userId, dragonTiger(0, new SqueezeService.SpotBet(DragonTigerSpot.DRAGON, 500L),
				new SqueezeService.SpotBet(DragonTigerSpot.TIGER, 1_000L)));

		assertThat(response.winner()).isEqualTo(DragonTigerGame.Winner.TIE);
		assertThat(response.totalPayout()).isEqualTo(750);
		assertThat(response.squeeze()).isEqualTo(new SqueezeCard.Target("TIGER", 0));
		assertThat(balance(userId)).isEqualTo(9_250);
		// 절반 반환은 bets.outcome LOSE + SETTLEMENT 거래로 남고, 자리마다 차감 뒤 지급 순서로 balance_after가 쌓인다.
		assertThat(jdbc.sql("""
				SELECT b.target || ':' || b.status || ':' || b.outcome || ':' || b.payout_amount FROM bets b
				WHERE b.round_id = ? ORDER BY b.id
				""").param(response.roundId()).query(String.class).list())
				.containsExactly("DT_DRAGON:SETTLED:LOSE:250", "DT_TIGER:SETTLED:LOSE:500");
		assertThat(jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list())
				.containsExactly("BET_DEBIT:-500:9500", "BET_DEBIT:-1000:8500", "SETTLEMENT:250:8750",
						"SETTLEMENT:500:9250");
	}

	@Test
	void retrySameRequestReturnsStoredResultAndDebitsOnce() throws Exception {
		long userId = newUser();
		UUID requestId = UUID.randomUUID();
		String body = "{\"requestId\":\"" + requestId + "\",\"target\":\"BANKER\",\"stake\":500,\"expectedRoundNo\":0}";

		String first = mvc.perform(post("/api/squeeze/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String second = mvc.perform(post("/api/squeeze/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(second).isEqualTo(first);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
		mvc.perform(post("/api/squeeze/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body.replace("500", "600")))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
	}

	@Test
	void staleStateInsufficientBalanceAndSevenPokerSeatChangeNothing() throws Exception {
		long userId = newUser();
		squeeze.dragonTiger(userId, dragonTiger(0, new SqueezeService.SpotBet(DragonTigerSpot.TIGER, 100L)));

		assertThatThrownBy(() -> squeeze.dragonTiger(userId, dragonTiger(0, new SqueezeService.SpotBet(DragonTigerSpot.TIGER, 100L))))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		setBalance(userId, 250);
		assertThatThrownBy(() -> squeeze.baccarat(userId, baccarat(0, BaccaratSide.PLAYER, 300)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));
		assertThat(balance(userId)).isEqualTo(250);

		long seated = newUser();
		mvc.perform(post("/api/seven-poker/rooms").header(DevHeaderAuthenticationFilter.HEADER, seated)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"name\":\"squeeze test\"}"))
				.andExpect(status().isOk());
		assertThatThrownBy(() -> squeeze.baccarat(seated, baccarat(0, BaccaratSide.PLAYER, 100)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("SEATED_IN_SEVEN_POKER"));
		assertThat(balance(seated)).isEqualTo(10_000);
	}

	@Test
	void httpValidationAndState() throws Exception {
		long userId = newUser();
		mvc.perform(post("/api/squeeze/baccarat/rounds").contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"target\":\"PLAYER\",\"stake\":100,\"expectedRoundNo\":0}"))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/squeeze/baccarat/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"target\":\"PLAYER\",\"stake\":150,\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BET"));
		mvc.perform(post("/api/squeeze/dragon-tiger/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"bets\":[],\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BET"));
		mvc.perform(post("/api/squeeze/dragon-tiger/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content("{\"bets\":[],\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(get("/api/squeeze/dragon-tiger/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(10_000))
				.andExpect(jsonPath("$.lastRoundNo").value(0));
		mvc.perform(get("/api/squeeze/poker/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isNotFound());
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	private long newUser() {
		return users.create("squeeze").userId();
	}

	private static SqueezeService.BaccaratRequest baccarat(int expectedRoundNo, BaccaratSide target, long stake) {
		return new SqueezeService.BaccaratRequest(UUID.randomUUID(), target, stake, expectedRoundNo);
	}

	private static SqueezeService.DragonTigerRequest dragonTiger(int expectedRoundNo, SqueezeService.SpotBet... bets) {
		return new SqueezeService.DragonTigerRequest(UUID.randomUUID(), List.of(bets), expectedRoundNo);
	}

	private List<String> transactions(long userId) {
		return jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list();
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
