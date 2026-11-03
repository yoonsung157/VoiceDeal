package com.voicedeal.dragontiger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;
import com.voicedeal.common.ApiException;
import com.voicedeal.livetable.LiveTableRules;
import com.voicedeal.livetable.LiveTableService;

import tools.jackson.databind.ObjectMapper;

/** 공유 드래곤 타이거 테이블의 규칙. 자리 4개에 나눠 걸 수 있고 한도는 예전과 같다(자리마다 100칩 단위, 한 판 합계 100~10,000칩). */
@Component
@Profile("!skeleton")
public class DragonTigerTableRules implements LiveTableRules<DragonTigerTableRules.Result> {

	static final String GAME_TYPE = "DRAGON_TIGER";
	static final int RULES_VERSION = 2;
	/** 화면의 첫 카드·두 번째 카드 공개와 결과 표시(frontend useDragonTiger의 시간과 같게) 뒤 가운데 결과를 2.5초 둔다. */
	static final long SHOW_MS = 500 + 1_000 + 1_200 + 2_500;

	/** 한 판의 결과. 카드 서열은 A=1 ~ K=13이다. */
	public record Result(Card dragon, Card tiger, int dragonRank, int tigerRank, DragonTigerGame.Winner winner,
			boolean suitedTie) {
	}

	private final DragonTigerRepository dragonTiger;
	private final JdbcClient jdbc;
	private final ObjectMapper mapper;

	public DragonTigerTableRules(DragonTigerRepository dragonTiger, JdbcClient jdbc, ObjectMapper mapper) {
		this.dragonTiger = dragonTiger;
		this.jdbc = jdbc;
		this.mapper = mapper;
	}

	@Override
	public String gameType() {
		return GAME_TYPE;
	}

	@Override
	public int decks() {
		return DragonTigerGame.DECKS;
	}

	@Override
	public List<Stake> validate(List<LiveTableService.BetRequest> bets) {
		if (bets == null) {
			throw ApiException.badRequest("INVALID_BET", "베팅 자리와 금액을 확인해 주세요.");
		}
		List<DragonTigerGame.Bet> parsed = new ArrayList<>();
		for (LiveTableService.BetRequest bet : bets) {
			if (bet == null || bet.spot() == null || bet.stake() == null) {
				throw ApiException.badRequest("INVALID_BET", "베팅 자리와 금액을 확인해 주세요.");
			}
			try {
				parsed.add(new DragonTigerGame.Bet(DragonTigerSpot.valueOf(bet.spot()), bet.stake()));
			} catch (IllegalArgumentException e) {
				throw ApiException.badRequest("INVALID_BET", "베팅 자리와 금액을 확인해 주세요.");
			}
		}
		try {
			DragonTigerGame.validateBets(parsed);
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BET", "자리마다 100칩 단위, 같은 자리는 한 번, 한 판 합계 100~10,000칩이에요.");
		}
		return parsed.stream().map(bet -> new Stake(bet.spot().target(), bet.stake())).toList();
	}

	@Override
	public String spotOf(String target) {
		return target.substring("DT_".length());
	}

	@Override
	public Result deal(CardSource cards) {
		Card dragon = cards.draw();
		Card tiger = cards.draw();
		return result(dragon, tiger);
	}

	static Result result(Card dragon, Card tiger) {
		int dragonRank = DragonTigerGame.rank(dragon);
		int tigerRank = DragonTigerGame.rank(tiger);
		DragonTigerGame.Winner winner = dragonRank > tigerRank ? DragonTigerGame.Winner.DRAGON
				: dragonRank < tigerRank ? DragonTigerGame.Winner.TIGER : DragonTigerGame.Winner.TIE;
		return new Result(dragon, tiger, dragonRank, tigerRank, winner,
				winner == DragonTigerGame.Winner.TIE && dragon.suit() == tiger.suit());
	}

	@Override
	public void store(long roundId, Result result) {
		dragonTiger.insertResult(roundId, new DragonTigerGame.Round(result.dragon(), result.tiger(), result.dragonRank(),
				result.tigerRank(), result.winner(), result.suitedTie(), List.of(), 0, 0));
	}

	@Override
	public Optional<Result> load(long roundId) {
		return jdbc.sql("SELECT dragon_suit, dragon_rank, tiger_suit, tiger_rank FROM dragon_tiger_results WHERE round_id = :roundId")
				.param("roundId", roundId)
				.query((rs, n) -> result(
						new Card(Suit.valueOf(rs.getString("dragon_suit")), Rank.values()[rs.getInt("dragon_rank") - 1]),
						new Card(Suit.valueOf(rs.getString("tiger_suit")), Rank.values()[rs.getInt("tiger_rank") - 1])))
				.optional();
	}

	/** 타이에서 드래곤·타이거 절반 반환은 bets.outcome 제약에 맞춰 LOSE와 지급액으로 남긴다(예전과 같음). */
	@Override
	public Payout payout(String target, long stake, Result result) {
		long amount = DragonTigerSpot.valueOf(spotOf(target)).payout(stake, result.winner(), result.suitedTie());
		return new Payout(amount >= stake * 2 ? "WIN" : "LOSE", amount);
	}

	@Override
	public String winner(Result result) {
		return result.winner().name();
	}

	@Override
	public long showMillis(Result result) {
		return SHOW_MS;
	}

	@Override
	public String rulesSnapshot() {
		Map<String, Object> odds = new LinkedHashMap<>();
		odds.put("DRAGON", 1);
		odds.put("TIGER", 1);
		odds.put("TIE", 8);
		odds.put("SUITED_TIE", 50);
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("table", "SHARED");
		rules.put("decks", DragonTigerGame.DECKS);
		rules.put("reshuffle", "SHOE_BELOW_ONE_FIFTH");
		rules.put("rankOrder", "A(1) < 2 < ... < K(13)");
		rules.put("oddsExcludingStake", odds);
		rules.put("tieReturnsHalfOfDragonTiger", true);
		rules.put("minStakePerSpot", DragonTigerGame.MIN_STAKE);
		rules.put("maxTotalStake", DragonTigerGame.MAX_TOTAL_STAKE);
		rules.put("stakeUnit", DragonTigerGame.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}

	@Override
	public List<String> road(long sessionId, int shoeNo) {
		return jdbc.sql("""
				SELECT r.winner FROM dragon_tiger_results r
				JOIN live_table_rounds l ON l.round_id = r.round_id
				JOIN game_rounds g ON g.id = r.round_id
				WHERE l.game_type = 'DRAGON_TIGER' AND l.shoe_no = :shoeNo AND g.session_id = :sessionId
				ORDER BY r.round_id
				""")
				.param("shoeNo", shoeNo)
				.param("sessionId", sessionId)
				.query(String.class)
				.list();
	}
}
