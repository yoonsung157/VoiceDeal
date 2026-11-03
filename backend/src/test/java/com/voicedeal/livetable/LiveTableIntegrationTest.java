package com.voicedeal.livetable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.ShuffledShoe;
import com.voicedeal.card.Suit;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

import tools.jackson.databind.ObjectMapper;

/** 공유 테이블의 베팅·취소·마감·정산·쉬기·새 슈를 실제 DB에서 확인한다. 스케줄러는 꺼 두고 서비스를 직접 부른다. */
class LiveTableIntegrationTest extends PostgresIntegrationTest {

	@Autowired
	LiveTableService service;

	@Autowired
	ObjectMapper mapper;

	record Player(long id, ApiClient client) {
	}

	@Test
	void baccaratTableTakesBetsFromEveryoneThenSettlesAndRestsWithoutWatchers() throws Exception {
		// 플레이어 9·K, 뱅커 2·3 → 플레이어 9 대 뱅커 5, 플레이어 승.
		resetTable("BACCARAT", card(Rank.NINE, Suit.SPADES), card(Rank.TWO, Suit.HEARTS), card(Rank.KING, Suit.DIAMONDS),
				card(Rank.THREE, Suit.CLUBS));
		service.advance("BACCARAT", 1);
		Player a = player();
		Player b = player();
		long roundId = roundId("BACCARAT");
		a.client().get("/api/baccarat/table").andExpect(status().isOk()).andExpect(jsonPath("$.phase").value("BETTING"))
				.andExpect(jsonPath("$.bettingSeconds").value(15));

		bet(a, "baccarat", roundId, "PLAYER", 1_000).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(9_000));
		bet(b, "baccarat", roundId, "BANKER", 500).andExpect(status().isOk());
		bet(a, "baccarat", roundId, "TIE", 100).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_BET"));
		b.client().get("/api/baccarat/table").andExpect(jsonPath("$.totals[0].spot").value("BANKER"))
				.andExpect(jsonPath("$.totals[1].spot").value("PLAYER")).andExpect(jsonPath("$.totals[1].amount").value(1_000))
				.andExpect(jsonPath("$.totals[1].players").value(1)).andExpect(jsonPath("$.myBets[0].spot").value("BANKER"));

		// 마감 전 취소하면 전부 돌려받고, 같은 자리에 다시 걸 수 있다.
		cancel(a, "baccarat", roundId).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(10_000));
		bet(a, "baccarat", roundId, "PLAYER", 1_000).andExpect(status().isOk());

		expire("BACCARAT");
		assertThat(service.close("BACCARAT")).isTrue();
		bet(b, "baccarat", roundId, "TIE", 100).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BETTING_CLOSED"));
		service.settle("BACCARAT");

		assertThat(balance(a)).isEqualTo(11_000);
		assertThat(balance(b)).isEqualTo(9_500);
		a.client().get("/api/baccarat/table").andExpect(jsonPath("$.phase").value("SHOWING"))
				.andExpect(jsonPath("$.result.winner").value("PLAYER")).andExpect(jsonPath("$.result.playerScore").value(9))
				.andExpect(jsonPath("$.myBets[0].outcome").value("WIN")).andExpect(jsonPath("$.myBets[0].payout").value(2_000))
				.andExpect(jsonPath("$.road.length()").value(0)).andExpect(jsonPath("$.settledAt").isNotEmpty());
		assertThat(count("SELECT count(*) FROM chip_transactions WHERE user_id = :id AND type = 'REFUND'", a.id())).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM bets b JOIN session_players sp ON sp.id = b.session_player_id "
				+ "WHERE sp.user_id = :id AND b.status = 'ACCEPTED'", a.id())).isZero();

		// 결과를 다 보여 준 뒤 보는 사람이 없으면 쉬고, 누가 오면 다음 판을 연다. 기록판에는 지난 판이 남는다.
		expire("BACCARAT");
		service.advance("BACCARAT", 0);
		a.client().get("/api/baccarat/table").andExpect(jsonPath("$.phase").value("IDLE"))
				.andExpect(jsonPath("$.road[0]").value("PLAYER"));
		service.advance("BACCARAT", 1);
		assertThat(roundId("BACCARAT")).isGreaterThan(roundId);
		bet(a, "baccarat", roundId, "PLAYER", 100).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_ROUND"));
	}

	@Test
	void baccaratHasNoMaximumButStaysWithinTheBalance() throws Exception {
		resetTable("BACCARAT");
		service.advance("BACCARAT", 1);
		Player a = player();
		jdbc.sql("UPDATE users SET chip_balance = 100000 WHERE id = :id").param("id", a.id()).update();
		long roundId = roundId("BACCARAT");
		bet(a, "baccarat", roundId, "BANKER", 100_100).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
		bet(a, "baccarat", roundId, "BANKER", 50_050).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_BET"));
		bet(a, "baccarat", roundId, "BANKER", 100_000).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(0));
	}

	@Test
	void dragonTigerTakesSeveralSpotsAndPaysTieWithHalfBack() throws Exception {
		resetTable("DRAGON_TIGER", card(Rank.SEVEN, Suit.HEARTS), card(Rank.SEVEN, Suit.SPADES));
		service.advance("DRAGON_TIGER", 1);
		Player a = player();
		long roundId = roundId("DRAGON_TIGER");
		a.client().post("/api/dragon-tiger/table/bets", body(roundId, "{\"spot\":\"DRAGON\",\"stake\":6000},{\"spot\":\"TIE\",\"stake\":5000}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BET"));
		a.client().post("/api/dragon-tiger/table/bets", body(roundId, "{\"spot\":\"DRAGON\",\"stake\":1000},{\"spot\":\"TIE\",\"stake\":500}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(8_500));
		expire("DRAGON_TIGER");
		service.close("DRAGON_TIGER");
		service.settle("DRAGON_TIGER");
		// 타이(무늬 다름): 드래곤 절반 500 + 타이 500×9 = 5,000.
		assertThat(balance(a)).isEqualTo(13_500);
		a.client().get("/api/dragon-tiger/table").andExpect(jsonPath("$.result.winner").value("TIE"))
				.andExpect(jsonPath("$.result.suitedTie").value(false)).andExpect(jsonPath("$.myBets[0].spot").value("DRAGON"))
				.andExpect(jsonPath("$.myBets[0].payout").value(500)).andExpect(jsonPath("$.myBets[1].payout").value(4_500));
	}

	@Test
	void shoeIsReshuffledBetweenRoundsWhenLessThanAFifthIsLeft() throws Exception {
		resetTable("BACCARAT");
		jdbc.sql("UPDATE live_tables SET shoe_pos = jsonb_array_length(shoe) - 50 WHERE game_type = 'BACCARAT'").update();
		int before = jdbc.sql("SELECT shoe_no FROM live_tables WHERE game_type = 'BACCARAT'").query(Integer.class).single();
		service.advance("BACCARAT", 1);
		Player a = player();
		a.client().get("/api/baccarat/table").andExpect(jsonPath("$.shoeNo").value(before + 1))
				.andExpect(jsonPath("$.newShoe").value(true)).andExpect(jsonPath("$.cardsLeft").value(416))
				.andExpect(jsonPath("$.road.length()").value(0));
	}

	private Player player() throws Exception {
		String login = uniqueLoginId();
		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/signup", "{\"loginId\":\"" + login + "\",\"password\":\"correct-horse\",\"nickname\":\"테이블\"}")
				.andExpect(status().isCreated());
		long id = jdbc.sql("SELECT id FROM users WHERE login_id = :login").param("login", login).query(Long.class).single();
		return new Player(id, client);
	}

	private org.springframework.test.web.servlet.ResultActions bet(Player p, String game, long roundId, String spot, long stake)
			throws Exception {
		return p.client().post("/api/" + game + "/table/bets", body(roundId, "{\"spot\":\"" + spot + "\",\"stake\":" + stake + "}"));
	}

	private org.springframework.test.web.servlet.ResultActions cancel(Player p, String game, long roundId) throws Exception {
		return p.client().post("/api/" + game + "/table/cancel",
				"{\"requestId\":\"" + UUID.randomUUID() + "\",\"roundId\":" + roundId + "}");
	}

	private static String body(long roundId, String bets) {
		return "{\"requestId\":\"" + UUID.randomUUID() + "\",\"roundId\":" + roundId + ",\"bets\":[" + bets + "]}";
	}

	private static Card card(Rank rank, Suit suit) {
		return new Card(suit, rank);
	}

	/** 테이블을 쉬는 상태로 두고, 앞에 적은 카드부터 나오는 새 슈(뒤는 섞인 8덱)를 넣는다. */
	private void resetTable(String game, Card... top) {
		List<Card> shoe = new ArrayList<>(List.of(top));
		shoe.addAll(ShuffledShoe.newShoe(8).remainingCards().subList(0, 416 - top.length));
		jdbc.sql("""
				UPDATE live_tables SET phase = 'IDLE', phase_ends_at = NULL, shoe = CAST(:shoe AS jsonb), shoe_pos = 0,
				       shoe_no = shoe_no + 1 WHERE game_type = :game
				""")
				.param("shoe", mapper.writeValueAsString(shoe))
				.param("game", game)
				.update();
	}

	private void expire(String game) {
		jdbc.sql("UPDATE live_tables SET phase_ends_at = now() - interval '1 second' WHERE game_type = :game")
				.param("game", game).update();
	}

	private long roundId(String game) {
		return jdbc.sql("SELECT round_id FROM live_tables WHERE game_type = :game").param("game", game).query(Long.class).single();
	}

	private long balance(Player p) {
		return count("SELECT chip_balance FROM users WHERE id = :id", p.id());
	}

	private long count(String sql, long id) {
		return jdbc.sql(sql).param("id", id).query(Long.class).single();
	}
}
