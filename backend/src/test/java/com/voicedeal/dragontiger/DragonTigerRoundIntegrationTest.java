package com.voicedeal.dragontiger;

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

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.dragontiger.DragonTigerRoundService.BetRequest;
import com.voicedeal.user.UserService;

/**
 * 드래곤 타이거 판·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DragonTigerRoundIntegrationTest {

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

	/** 다음 판들의 [드래곤, 타이거] 카드. 비어 있으면 실제 슈에서 뽑는다. */
	static class ScriptedDealer extends DragonTigerDealer {

		final Deque<Card[]> next = new ArrayDeque<>();

		@Override
		public synchronized Card[] deal() {
			Card[] scripted = next.poll();
			return scripted != null ? scripted : super.deal();
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedDealer scriptedDealer() {
			return new ScriptedDealer();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	DragonTigerRoundService rounds;

	@Autowired
	ScriptedDealer dealer;

	@BeforeEach
	void clearScript() {
		dealer.next.clear();
	}

	@Test
	void dealDebitsEachSpotThenPaysWinnersAndRecordsEverything() {
		long userId = newUser();
		deal(Rank.KING, Suit.SPADES, Rank.FOUR, Suit.HEARTS);

		var response = rounds.deal(userId, request(0, bet("DRAGON", 1_000), bet("TIGER", 200), bet("TIE", 100)));

		assertThat(response.roundNo()).isEqualTo(1);
		assertThat(response.dragonRank()).isEqualTo(13);
		assertThat(response.tigerRank()).isEqualTo(4);
		assertThat(response.winner()).isEqualTo(DragonTigerGame.Winner.DRAGON);
		assertThat(response.totalStake()).isEqualTo(1_300);
		assertThat(response.totalPayout()).isEqualTo(2_000);
		assertThat(response.balanceAfter()).isEqualTo(10_700);
		assertThat(balance(userId)).isEqualTo(10_700);

		assertThat(jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list())
				.containsExactly("BET_DEBIT:-1000:9000", "BET_DEBIT:-200:8800", "BET_DEBIT:-100:8700",
						"SETTLEMENT:2000:10700");
		assertThat(jdbc.sql("""
				SELECT target || ':' || status || ':' || outcome || ':' || payout_amount FROM bets
				WHERE round_id = ? ORDER BY id
				""").param(response.roundId()).query(String.class).list())
				.containsExactly("DT_DRAGON:SETTLED:WIN:2000", "DT_TIGER:SETTLED:LOSE:0", "DT_TIE:SETTLED:LOSE:0");
		assertThat(jdbc.sql("""
				SELECT dragon_suit || dragon_rank || ',' || tiger_suit || tiger_rank || ',' || winner
				FROM dragon_tiger_results WHERE round_id = ?
				""").param(response.roundId()).query(String.class).single()).isEqualTo("SPADES13,HEARTS4,DRAGON");
		assertThat(jdbc.sql("SELECT status || ':' || (rules_snapshot->>'gameType') FROM game_rounds WHERE id = ?")
				.param(response.roundId()).query(String.class).single()).isEqualTo("SETTLED:DRAGON_TIGER");
	}

	@Test
	void tieRefundsHalfAndPaysSuitedTie() {
		long userId = newUser();
		deal(Rank.FIVE, Suit.CLUBS, Rank.FIVE, Suit.CLUBS);

		var response = rounds.deal(userId, request(0, bet("TIGER", 1_000), bet("SUITED_TIE", 100)));

		assertThat(response.suitedTie()).isTrue();
		assertThat(response.bets()).extracting("outcome").containsExactly(DragonTigerGame.Outcome.HALF,
				DragonTigerGame.Outcome.WIN);
		assertThat(response.totalPayout()).isEqualTo(500 + 5_100);
		assertThat(balance(userId)).isEqualTo(10_000 - 1_100 + 5_600);
		assertThat(jdbc.sql("SELECT outcome || ':' || payout_amount FROM bets WHERE round_id = ? ORDER BY id")
				.param(response.roundId()).query(String.class).list()).containsExactly("LOSE:500", "WIN:5100");
	}

	@Test
	void losingDealCreatesNoSettlementTransaction() {
		long userId = newUser();
		deal(Rank.ACE, Suit.CLUBS, Rank.TWO, Suit.HEARTS);

		var response = rounds.deal(userId, request(0, bet("DRAGON", 500), bet("TIE", 500)));

		assertThat(response.totalPayout()).isZero();
		assertThat(balance(userId)).isEqualTo(9_000);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isZero();
	}

	@Test
	void retrySameRequestReturnsStoredResultAndDebitsOnce() throws Exception {
		long userId = newUser();
		UUID requestId = UUID.randomUUID();
		String body = body(requestId, 0, "DRAGON", 1_000);

		String first = mvc.perform(post("/api/dragon-tiger/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String second = mvc.perform(post("/api/dragon-tiger/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(second).isEqualTo(first);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);

		mvc.perform(post("/api/dragon-tiger/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content(body(requestId, 0, "TIGER", 1_000)))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
		mvc.perform(get("/api/requests/" + requestId).header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.actionType").value("DRAGON_TIGER_DEAL"));
	}

	@Test
	void staleStateAndInsufficientBalanceChangeNothing() {
		long userId = newUser();
		rounds.deal(userId, request(0, bet("DRAGON", 100)));

		assertThatThrownBy(() -> rounds.deal(userId, request(0, bet("DRAGON", 100))))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		setBalance(userId, 250);
		assertThatThrownBy(() -> rounds.deal(userId, request(1, bet("DRAGON", 200), bet("TIGER", 100))))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));

		assertThat(balance(userId)).isEqualTo(250);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
	}

	@Test
	void seatedInSevenPokerCannotDeal() throws Exception {
		long userId = newUser();
		mvc.perform(post("/api/seven-poker/rooms").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"name\":\"dragon tiger test\"}"))
				.andExpect(status().isOk());

		assertThatThrownBy(() -> rounds.deal(userId, request(0, bet("DRAGON", 100))))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.code()).isEqualTo("SEATED_IN_SEVEN_POKER"));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	@Test
	void httpValidationAndState() throws Exception {
		long userId = newUser();

		mvc.perform(post("/api/dragon-tiger/rounds").contentType(MediaType.APPLICATION_JSON)
				.content(body(UUID.randomUUID(), 0, "DRAGON", 100)))
				.andExpect(status().isUnauthorized());
		for (String bad : new String[] { body(UUID.randomUUID(), 0, "DRAGON", 150),
				body(UUID.randomUUID(), 0, "PLAYER", 100),
				"{\"requestId\":\"" + UUID.randomUUID() + "\",\"expectedRoundNo\":0,\"bets\":[]}",
				"{\"requestId\":\"" + UUID.randomUUID() + "\",\"expectedRoundNo\":0,\"bets\":["
						+ "{\"spot\":\"TIE\",\"stake\":100},{\"spot\":\"TIE\",\"stake\":100}]}",
				"{\"requestId\":\"" + UUID.randomUUID() + "\",\"expectedRoundNo\":0,\"bets\":["
						+ "{\"spot\":\"DRAGON\",\"stake\":10000},{\"spot\":\"TIGER\",\"stake\":100}]}" }) {
			mvc.perform(post("/api/dragon-tiger/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
					.contentType(MediaType.APPLICATION_JSON).content(bad))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BET"));
		}
		mvc.perform(post("/api/dragon-tiger/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON).content("{\"bets\":[],\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(get("/api/dragon-tiger/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(10_000))
				.andExpect(jsonPath("$.lastRoundNo").value(0));
		assertThat(balance(userId)).isEqualTo(10_000);
	}

	private void deal(Rank dragonRank, Suit dragonSuit, Rank tigerRank, Suit tigerSuit) {
		dealer.next.add(new Card[] { new Card(dragonSuit, dragonRank), new Card(tigerSuit, tigerRank) });
	}

	private long newUser() {
		return users.create("dragon").userId();
	}

	private static BetRequest bet(String spot, long stake) {
		return new BetRequest(spot, stake);
	}

	private static DragonTigerRoundService.DealRequest request(int expectedRoundNo, BetRequest... bets) {
		return new DragonTigerRoundService.DealRequest(UUID.randomUUID(), List.of(bets), expectedRoundNo);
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
