package com.voicedeal.videopoker;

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
import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.shop.ShopService;
import com.voicedeal.user.UserService;
import com.voicedeal.videopoker.VideoPokerService.DealRequest;
import com.voicedeal.videopoker.VideoPokerService.DrawRequest;
import com.voicedeal.videopoker.VideoPokerService.Phase;
import com.voicedeal.videopoker.VideoPokerService.RoundView;

/**
 * 비디오 포커 한 판(받기 → 바꾸기)·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다.
 * 덱은 처음 5장이 받는 카드, 그다음이 바꿀 때 순서대로 들어오는 카드다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class VideoPokerIntegrationTest {

	private static final String SCHEMA = "vd_vp_" + UUID.randomUUID().toString().replace("-", "");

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

	/** 다음 판들의 덱 앞부분. 비어 있으면 실제로 섞은 덱을 쓴다. 적은 카드 뒤에는 남은 카드를 이어 붙인다. */
	static class ScriptedDecks extends VideoPokerDeckFactory {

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
	VideoPokerService videoPoker;

	@Autowired
	ScriptedDecks decks;

	@Autowired
	ShopService shop;

	@BeforeEach
	void clearScript() {
		decks.next.clear();
	}

	@Test
	void dealDebitsThenDrawReplacesUnheldCardsAndPays() {
		long userId = newUser();
		decks.next.add(VideoPokerRulesTest.cards("KS KH 2D 7C 9S KD 3H 4C"));

		RoundView dealt = videoPoker.deal(userId, deal(0, 500));
		assertThat(dealt.phase()).isEqualTo(Phase.DEALT);
		assertThat(dealt.cards()).isEqualTo(VideoPokerRulesTest.cards("KS KH 2D 7C 9S"));
		assertThat(dealt.hand()).isEqualTo(VideoPokerHand.JACKS_OR_BETTER);
		assertThat(dealt.payout()).isNull();
		assertThat(dealt.held()).isNull();
		assertThat(dealt.balanceAfter()).isEqualTo(9_500);
		assertThat(balance(userId)).isEqualTo(9_500);

		// 자리 순서를 섞어 보내도 정렬해 처리한다.
		RoundView drawn = videoPoker.draw(userId, dealt.roundId(), draw(List.of(1, 0), 0));
		assertThat(drawn.phase()).isEqualTo(Phase.SETTLED);
		assertThat(drawn.cards()).isEqualTo(VideoPokerRulesTest.cards("KS KH KD 3H 4C"));
		assertThat(drawn.held()).containsExactly(0, 1);
		assertThat(drawn.hand()).isEqualTo(VideoPokerHand.THREE_OF_A_KIND);
		assertThat(drawn.outcome()).isEqualTo("WIN");
		assertThat(drawn.payout()).isEqualTo(1_500);
		assertThat(drawn.balanceAfter()).isEqualTo(11_000);
		assertThat(balance(userId)).isEqualTo(11_000);

		assertThat(jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list())
				.containsExactly("BET_DEBIT:-500:9500", "SETTLEMENT:1500:11000");
		assertThat(jdbc.sql("SELECT target || ':' || status || ':' || outcome || ':' || payout_amount FROM bets "
				+ "WHERE round_id = ?").param(dealt.roundId()).query(String.class).single())
				.isEqualTo("VIDEO_POKER:SETTLED:WIN:1500");
		assertThat(jdbc.sql("""
				SELECT r.status || ':' || (r.rules_snapshot->>'variant') || ':' || v.phase || ':'
				    || jsonb_array_length(v.state->'deck')
				FROM game_rounds r JOIN video_poker_rounds v ON v.round_id = r.id WHERE r.id = ?
				""").param(dealt.roundId()).query(String.class).single())
				.isEqualTo("SETTLED:JACKS_OR_BETTER_8_5:SETTLED:0");
	}

	@Test
	void jacksPairIsPushAndNothingLosesWithoutSettlement() {
		long userId = newUser();
		decks.next.add(VideoPokerRulesTest.cards("JS JH 2D 7C 9S"));
		RoundView push = videoPoker.draw(userId, videoPoker.deal(userId, deal(0, 1_000)).roundId(),
				draw(List.of(0, 1, 2, 3, 4), 0));
		assertThat(push.outcome()).isEqualTo("PUSH");
		assertThat(push.payout()).isEqualTo(1_000);
		assertThat(balance(userId)).isEqualTo(10_000);

		decks.next.add(VideoPokerRulesTest.cards("2S 5H 8D 10C QS 3D 4S 6C 9H KH"));
		RoundView lose = videoPoker.draw(userId, videoPoker.deal(userId, deal(1, 1_000)).roundId(), draw(List.of(), 0));
		assertThat(lose.cards()).isEqualTo(VideoPokerRulesTest.cards("3D 4S 6C 9H KH"));
		assertThat(lose.outcome()).isEqualTo("LOSE");
		assertThat(lose.payout()).isZero();
		assertThat(balance(userId)).isEqualTo(9_000);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isEqualTo(1);
	}

	@Test
	void retrySameDrawReturnsStoredResultAndPaysOnce() throws Exception {
		long userId = newUser();
		decks.next.add(VideoPokerRulesTest.cards("AS KS QS JS 2H 10S"));
		RoundView dealt = videoPoker.deal(userId, deal(0, 100));
		UUID requestId = UUID.randomUUID();
		String body = "{\"requestId\":\"" + requestId + "\",\"held\":[0,1,2,3],\"expectedVersion\":0}";

		String first = mvc.perform(post("/api/video-poker/rounds/" + dealt.roundId() + "/draw")
				.header(DevHeaderAuthenticationFilter.HEADER, userId).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andExpect(jsonPath("$.hand").value("ROYAL_FLUSH"))
				.andReturn().getResponse().getContentAsString();
		String second = mvc.perform(post("/api/video-poker/rounds/" + dealt.roundId() + "/draw")
				.header(DevHeaderAuthenticationFilter.HEADER, userId).contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + requestId + "\",\"held\":[3,2,1,0],\"expectedVersion\":0}"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat(second).isEqualTo(first);
		assertThat(balance(userId)).isEqualTo(9_900 + 25_000);
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'SETTLEMENT'", userId))
				.isEqualTo(1);
		mvc.perform(post("/api/video-poker/rounds/" + dealt.roundId() + "/draw")
				.header(DevHeaderAuthenticationFilter.HEADER, userId).contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + requestId + "\",\"held\":[0],\"expectedVersion\":0}"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
	}

	@Test
	void roundRulesBlockStaleOrRepeatedRequests() {
		long userId = newUser();
		RoundView dealt = videoPoker.deal(userId, deal(0, 100));

		assertThatThrownBy(() -> videoPoker.deal(userId, deal(1, 100)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("ROUND_IN_PROGRESS"));
		assertThatThrownBy(() -> videoPoker.draw(userId, dealt.roundId(), draw(List.of(), 1)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		videoPoker.draw(userId, dealt.roundId(), draw(List.of(), 0));
		assertThatThrownBy(() -> videoPoker.draw(userId, dealt.roundId(), draw(List.of(), 1)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("ROUND_FINISHED"));
		assertThatThrownBy(() -> videoPoker.deal(userId, deal(0, 100)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("STALE_STATE"));
		setBalance(userId, 100);
		assertThatThrownBy(() -> videoPoker.deal(userId, deal(1, 200)))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_BALANCE"));
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = ? AND type = 'BET_DEBIT'", userId))
				.isEqualTo(1);
	}

	@Test
	void stateResumesDealtRoundWithoutDeckAndIdleRoundSettlesAsHeld() throws Exception {
		long userId = newUser();
		decks.next.add(VideoPokerRulesTest.cards("QS QH 4D 4C 9S"));
		RoundView dealt = videoPoker.deal(userId, deal(0, 200));

		mvc.perform(get("/api/video-poker/state").header(DevHeaderAuthenticationFilter.HEADER, userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.balance").value(9_800))
				.andExpect(jsonPath("$.lastRoundNo").value(1))
				.andExpect(jsonPath("$.round.phase").value("DEALT"))
				.andExpect(jsonPath("$.round.hand").value("TWO_PAIR"))
				.andExpect(jsonPath("$.round.cards.length()").value(5))
				.andExpect(jsonPath("$.round.deck").doesNotExist());

		// 3시간 넘게 지난 판은 다음 조회 때 5장을 그대로 남긴 채 정산된다(투페어 2배).
		jdbc.sql("UPDATE video_poker_rounds SET last_action_at = now() - interval '4 hours' WHERE round_id = ?")
				.param(dealt.roundId()).update();
		var state = videoPoker.state(userId);
		assertThat(state.round().phase()).isEqualTo(Phase.SETTLED);
		assertThat(state.round().held()).containsExactly(0, 1, 2, 3, 4);
		assertThat(state.round().cards()).isEqualTo(VideoPokerRulesTest.cards("QS QH 4D 4C 9S"));
		assertThat(state.round().payout()).isEqualTo(400);
		assertThat(state.balance()).isEqualTo(10_200);
		assertThat(balance(userId)).isEqualTo(10_200);
	}

	@Test
	void idleRoundDoesNotBlockShop() {
		long userId = newUser();
		setBalance(userId, 50_000);
		decks.next.add(VideoPokerRulesTest.cards("2S 7H 9D JC KS"));
		RoundView dealt = videoPoker.deal(userId, deal(0, 200));
		// 방치된 판은 상점 구매 앞에서 5장을 그대로 남긴 채 정산된다(노 페어라 받는 칩 없음).
		jdbc.sql("UPDATE video_poker_rounds SET last_action_at = now() - interval '4 hours' WHERE round_id = ?")
				.param(dealt.roundId()).update();
		assertThat(shop.buy(userId, "BACK_NEON", UUID.randomUUID()).balanceAfter()).isEqualTo(50_000 - 200 - neonPrice());
		assertThat(videoPoker.state(userId).round().phase()).isEqualTo(Phase.SETTLED);
	}

	@Test
	void httpValidation() throws Exception {
		long userId = newUser();
		mvc.perform(post("/api/video-poker/rounds").contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"stake\":100,\"expectedRoundNo\":0}"))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/video-poker/rounds").header(DevHeaderAuthenticationFilter.HEADER, userId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"stake\":150,\"expectedRoundNo\":0}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_STAKE"));
		RoundView dealt = videoPoker.deal(userId, deal(0, 100));
		for (String held : List.of("[5]", "[-1]", "[1,1]")) {
			mvc.perform(post("/api/video-poker/rounds/" + dealt.roundId() + "/draw")
					.header(DevHeaderAuthenticationFilter.HEADER, userId).contentType(MediaType.APPLICATION_JSON)
					.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"held\":" + held + ",\"expectedVersion\":0}"))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_HELD"));
		}
		mvc.perform(post("/api/video-poker/rounds/" + dealt.roundId() + "/draw")
				.header(DevHeaderAuthenticationFilter.HEADER, newUser()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"held\":[],\"expectedVersion\":0}"))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ROUND_NOT_FOUND"));
	}

	private long newUser() {
		return users.create("poker_player").userId();
	}

	private static DealRequest deal(int expectedRoundNo, long stake) {
		return new DealRequest(UUID.randomUUID(), stake, expectedRoundNo);
	}

	private static DrawRequest draw(List<Integer> held, long expectedVersion) {
		return new DrawRequest(UUID.randomUUID(), held, expectedVersion);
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
