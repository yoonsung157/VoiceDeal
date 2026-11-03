package com.voicedeal.baccarat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.common.ApiException;
import com.voicedeal.livetable.LiveTableRules;
import com.voicedeal.livetable.LiveTableService;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** 공유 바카라 테이블의 규칙. 한 판에 한 사람은 플레이어·뱅커·타이 중 한 곳에 100~10,000칩(예전 혼자 하던 방식과 같은 한도)을 건다. */
@Component
@Profile("!skeleton")
public class BaccaratTableRules implements LiveTableRules<BaccaratResult> {

	static final String GAME_TYPE = "BACCARAT";
	static final int RULES_VERSION = 2;
	/** 화면의 카드 한 장 공개 간격과 가운데 결과 표시 시간(frontend useBaccarat의 REVEAL_MS·RESULT_SHOW_MS와 같게). */
	static final long REVEAL_MS = 1_300;
	static final long RESULT_MS = 2_500;
	private static final TypeReference<List<Card>> CARDS = new TypeReference<>() {
	};

	private final BaccaratRepository baccarat;
	private final JdbcClient jdbc;
	private final ObjectMapper mapper;

	public BaccaratTableRules(BaccaratRepository baccarat, JdbcClient jdbc, ObjectMapper mapper) {
		this.baccarat = baccarat;
		this.jdbc = jdbc;
		this.mapper = mapper;
	}

	@Override
	public String gameType() {
		return GAME_TYPE;
	}

	@Override
	public int decks() {
		return BaccaratGame.DECKS;
	}

	@Override
	public List<Stake> validate(List<LiveTableService.BetRequest> bets) {
		if (bets == null || bets.size() != 1 || bets.get(0) == null || bets.get(0).spot() == null
				|| bets.get(0).stake() == null) {
			throw ApiException.badRequest("INVALID_BET", "바카라는 한 판에 플레이어·뱅커·타이 중 한 곳에만 걸 수 있어요.");
		}
		BaccaratSide side;
		try {
			side = BaccaratSide.valueOf(bets.get(0).spot());
			BaccaratSettlement.validateStake(bets.get(0).stake());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BET", "베팅 금액은 100~10,000칩, 100칩 단위예요.");
		}
		return List.of(new Stake(side.name(), bets.get(0).stake()));
	}

	@Override
	public String spotOf(String target) {
		return target;
	}

	@Override
	public BaccaratResult deal(CardSource cards) {
		return BaccaratGame.play(cards);
	}

	@Override
	public void store(long roundId, BaccaratResult result) {
		baccarat.insertResult(roundId, mapper.writeValueAsString(result.playerCards()),
				mapper.writeValueAsString(result.bankerCards()), result);
	}

	@Override
	public Optional<BaccaratResult> load(long roundId) {
		return jdbc.sql("""
				SELECT player_cards::text AS player_cards, banker_cards::text AS banker_cards, player_score, banker_score, winner
				FROM baccarat_results WHERE round_id = :roundId
				""")
				.param("roundId", roundId)
				.query((rs, n) -> new BaccaratResult(mapper.readValue(rs.getString("player_cards"), CARDS),
						mapper.readValue(rs.getString("banker_cards"), CARDS), rs.getInt("player_score"),
						rs.getInt("banker_score"), BaccaratSide.valueOf(rs.getString("winner"))))
				.optional();
	}

	@Override
	public Payout payout(String target, long stake, BaccaratResult result) {
		Settlement settlement = BaccaratSettlement.settle(BaccaratSide.valueOf(target), stake, result.winner());
		return new Payout(settlement.outcome().name(), settlement.payoutAmount());
	}

	@Override
	public String winner(BaccaratResult result) {
		return result.winner().name();
	}

	@Override
	public long showMillis(BaccaratResult result) {
		return (result.playerCards().size() + result.bankerCards().size()) * REVEAL_MS + RESULT_MS;
	}

	@Override
	public String rulesSnapshot() {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("table", "SHARED");
		rules.put("payoutIncludingStake", Map.of("PLAYER", "2", "BANKER", "1.95", "TIE", "9"));
		rules.put("tieRefundsPlayerAndBanker", true);
		rules.put("oneSpotPerPlayer", true);
		rules.put("minStake", BaccaratSettlement.MIN_STAKE);
		rules.put("maxStake", BaccaratSettlement.MAX_STAKE);
		rules.put("stakeUnit", BaccaratSettlement.STAKE_UNIT);
		rules.put("deckPolicy", Map.of("decks", BaccaratGame.DECKS, "reshuffle", "SHOE_BELOW_ONE_FIFTH"));
		return mapper.writeValueAsString(rules);
	}

	@Override
	public List<String> road(long sessionId, int shoeNo) {
		return jdbc.sql("""
				SELECT r.winner FROM baccarat_results r
				JOIN live_table_rounds l ON l.round_id = r.round_id
				JOIN game_rounds g ON g.id = r.round_id
				WHERE l.game_type = 'BACCARAT' AND l.shoe_no = :shoeNo AND g.session_id = :sessionId
				ORDER BY r.round_id
				""")
				.param("shoeNo", shoeNo)
				.param("sessionId", sessionId)
				.query(String.class)
				.list();
	}
}
