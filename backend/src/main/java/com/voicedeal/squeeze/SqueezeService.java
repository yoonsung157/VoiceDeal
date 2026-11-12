package com.voicedeal.squeeze;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.baccarat.BaccaratGame;
import com.voicedeal.baccarat.BaccaratRepository;
import com.voicedeal.baccarat.BaccaratResult;
import com.voicedeal.baccarat.BaccaratSettlement;
import com.voicedeal.baccarat.BaccaratSide;
import com.voicedeal.baccarat.Settlement;
import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.chip.ChipService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.RequestHash;
import com.voicedeal.dragontiger.DragonTigerGame;
import com.voicedeal.dragontiger.DragonTigerRepository;
import com.voicedeal.dragontiger.DragonTigerSpot;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.game.InstantRounds;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 바카라(스퀴즈)·드래곤타이거(스퀴즈) 한 판(2026-11-04). 공유 판이 아니라 혼자 하는 판이라 너구리 찾기처럼 한 요청에서
 * 차감·카드 배분·결과·정산을 한 짧은 트랜잭션으로 끝낸다(공통 순서는 InstantRounds). 판이 끝난 뒤 고를 것이 없으므로 화면이 카드를 조이는 동안
 * 나가도 칩은 이미 정산돼 있다. 응답의 squeeze가 화면에서 직접 조일 카드 한 장이다. 잠금 순서는 사용자 → 세션 → 라운드.
 */
@Service
@Profile("!skeleton")
public class SqueezeService {

	static final String BACCARAT = "BACCARAT_SQUEEZE";
	static final String DRAGON_TIGER = "DRAGON_TIGER_SQUEEZE";
	static final String ACTION_BACCARAT = "BACCARAT_SQUEEZE_PLAY";
	static final String ACTION_DRAGON_TIGER = "DT_SQUEEZE_PLAY";
	static final int RULES_VERSION = 1;

	public record BaccaratRequest(UUID requestId, BaccaratSide target, Long stake, Integer expectedRoundNo) {
	}

	public record BaccaratResponse(UUID requestId, long roundId, int roundNo, BaccaratSide target, long stake,
			List<Card> playerCards, List<Card> bankerCards, int playerScore, int bankerScore, BaccaratSide winner,
			String outcome, long payout, long balanceAfter, SqueezeCard.Target squeeze) {
	}

	public record SpotBet(DragonTigerSpot spot, Long stake) {
	}

	public record DragonTigerRequest(UUID requestId, List<SpotBet> bets, Integer expectedRoundNo) {
	}

	public record DragonTigerResponse(UUID requestId, long roundId, int roundNo, Card dragon, Card tiger, int dragonRank,
			int tigerRank, DragonTigerGame.Winner winner, boolean suitedTie, List<DragonTigerGame.BetResult> bets,
			long totalStake, long totalPayout, long balanceAfter, SqueezeCard.Target squeeze) {
	}

	public record StateResponse(long balance, int lastRoundNo) {
	}

	private final UserRepository users;
	private final GameSessionRepository sessions;
	private final InstantRounds rounds;
	private final BaccaratRepository baccarat;
	private final DragonTigerRepository dragonTiger;
	private final SqueezeDeck deck;
	private final ObjectMapper mapper;
	/** game_rounds.rules_snapshot. 바뀌지 않으므로 서비스가 뜰 때 게임마다 한 번 만든다. */
	private final String baccaratRules;
	private final String dragonTigerRules;

	public SqueezeService(UserRepository users, GameSessionRepository sessions, InstantRounds rounds,
			BaccaratRepository baccarat, DragonTigerRepository dragonTiger, SqueezeDeck deck, ObjectMapper mapper) {
		this.users = users;
		this.sessions = sessions;
		this.rounds = rounds;
		this.baccarat = baccarat;
		this.dragonTiger = dragonTiger;
		this.deck = deck;
		this.mapper = mapper;
		this.baccaratRules = rulesSnapshot(mapper, BACCARAT);
		this.dragonTigerRules = rulesSnapshot(mapper, DRAGON_TIGER);
	}

	/** game은 화면 경로 이름(baccarat·dragon-tiger)이다. */
	@Transactional(readOnly = true)
	public StateResponse state(long userId, String game) {
		String gameType = switch (game) {
			case "baccarat" -> BACCARAT;
			case "dragon-tiger" -> DRAGON_TIGER;
			default -> throw ApiException.notFound("GAME_NOT_FOUND", "없는 게임입니다.");
		};
		long balance = users.findBalance(userId).orElseThrow(ChipService::userNotFound);
		int lastRoundNo = sessions.findOpenSeat(userId, gameType).map(seat -> sessions.lastRoundNo(seat.sessionId()))
				.orElse(0);
		return new StateResponse(balance, lastRoundNo);
	}

	@Transactional
	public BaccaratResponse baccarat(long userId, BaccaratRequest request) {
		if (request.requestId() == null || request.target() == null || request.stake() == null
				|| request.expectedRoundNo() == null || request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, target, stake, expectedRoundNo가 필요합니다.");
		}
		long stake = request.stake();
		try {
			BaccaratSettlement.validateStake(stake);
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BET", "베팅 금액은 100칩 이상, 100칩 단위예요.");
		}
		String hash = RequestHash.of(ACTION_BACCARAT, "game=" + BACCARAT, "target=" + request.target(), "stake=" + stake,
				"expectedRoundNo=" + request.expectedRoundNo());
		var round = new InstantRounds.Request(request.requestId(), ACTION_BACCARAT, BACCARAT, hash,
				request.expectedRoundNo(), stake, baccaratRules);
		return rounds.play(userId, round, BaccaratResponse.class, () -> {
			BaccaratResult result = BaccaratGame.play(deck.shuffle());
			Settlement settlement = BaccaratSettlement.settle(request.target(), stake, result.winner());
			// 지면 지급 0으로 정산만 하고 거래를 만들지 않는다. 무승부 원금 반환은 SETTLEMENT로 남긴다.
			return new InstantRounds.Outcome<>(
					List.of(new InstantRounds.Bet(request.target().name(), stake, settlement.outcome().name(),
							settlement.payoutAmount())),
					roundId -> baccarat.insertResult(roundId, mapper.writeValueAsString(result.playerCards()),
							mapper.writeValueAsString(result.bankerCards()), result),
					(roundId, roundNo, balance) -> new BaccaratResponse(request.requestId(), roundId, roundNo,
							request.target(), stake, result.playerCards(), result.bankerCards(), result.playerScore(),
							result.bankerScore(), result.winner(), settlement.outcome().name(),
							settlement.payoutAmount(), balance, SqueezeCard.baccarat(request.target(), result)));
		});
	}

	@Transactional
	public DragonTigerResponse dragonTiger(long userId, DragonTigerRequest request) {
		if (request.requestId() == null || request.bets() == null || request.expectedRoundNo() == null
				|| request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, bets, expectedRoundNo가 필요합니다.");
		}
		List<DragonTigerGame.Bet> bets = new ArrayList<>();
		long totalStake;
		try {
			for (SpotBet bet : request.bets()) {
				if (bet == null || bet.spot() == null || bet.stake() == null) {
					throw new IllegalArgumentException("spot and stake are required");
				}
				bets.add(new DragonTigerGame.Bet(bet.spot(), bet.stake()));
			}
			totalStake = DragonTigerGame.validateBets(bets);
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BET", "자리마다 100칩 단위, 같은 자리는 한 번, 한 판 합계 100칩 이상이에요.");
		}
		// 자리 순서가 달라도 같은 요청이면 같은 해시가 되게 정렬한다.
		List<String> fields = new ArrayList<>(List.of("game=" + DRAGON_TIGER, "expectedRoundNo=" + request.expectedRoundNo()));
		bets.stream().sorted(Comparator.comparing(DragonTigerGame.Bet::spot))
				.forEach(bet -> fields.add(bet.spot() + "=" + bet.stake()));
		String hash = RequestHash.of(ACTION_DRAGON_TIGER, fields.toArray(String[]::new));
		var round = new InstantRounds.Request(request.requestId(), ACTION_DRAGON_TIGER, DRAGON_TIGER, hash,
				request.expectedRoundNo(), totalStake, dragonTigerRules);
		return rounds.play(userId, round, DragonTigerResponse.class, () -> {
			CardSource cards = deck.shuffle();
			Card dragon = cards.draw();
			Card tiger = cards.draw();
			DragonTigerGame.Round played = DragonTigerGame.play(dragon, tiger, bets);
			// 자리마다 bets 한 줄(건 순서). 타이 절반 반환(HALF)은 bets.outcome에 LOSE로 두고 돌려받은 칩은 SETTLEMENT로 남긴다.
			List<InstantRounds.Bet> settled = played.bets().stream()
					.map(bet -> new InstantRounds.Bet(bet.spot().target(), bet.stake(),
							bet.outcome() == DragonTigerGame.Outcome.WIN ? "WIN" : "LOSE", bet.payout()))
					.toList();
			long dragonStake = stakeOn(bets, DragonTigerSpot.DRAGON);
			long tigerStake = stakeOn(bets, DragonTigerSpot.TIGER);
			return new InstantRounds.Outcome<>(settled, roundId -> dragonTiger.insertResult(roundId, played),
					(roundId, roundNo, balance) -> new DragonTigerResponse(request.requestId(), roundId, roundNo, dragon,
							tiger, played.dragonRank(), played.tigerRank(), played.winner(), played.suitedTie(),
							played.bets(), played.totalStake(), played.totalPayout(), balance,
							SqueezeCard.dragonTiger(dragonStake, tigerStake)));
		});
	}

	private static long stakeOn(List<DragonTigerGame.Bet> bets, DragonTigerSpot spot) {
		return bets.stream().filter(bet -> bet.spot() == spot).mapToLong(DragonTigerGame.Bet::stake).sum();
	}

	private static String rulesSnapshot(ObjectMapper mapper, String gameType) {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", gameType);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("table", "SOLO");
		rules.put("squeeze", "LAST_CARD_OF_BET_SIDE");
		rules.put("deckPolicy", Map.of("decks", SqueezeDeck.DECKS, "reshuffle", "EVERY_ROUND"));
		if (gameType.equals(BACCARAT)) {
			rules.put("payoutIncludingStake", Map.of("PLAYER", "2", "BANKER", "1.95", "TIE", "9"));
			rules.put("tieRefundsPlayerAndBanker", true);
			rules.put("oneSpotPerRound", true);
			rules.put("minStake", BaccaratSettlement.MIN_STAKE);
			rules.put("stakeUnit", BaccaratSettlement.STAKE_UNIT);
		} else {
			rules.put("oddsExcludingStake", Map.of("DRAGON", 1, "TIGER", 1, "TIE", 8, "SUITED_TIE", 50));
			rules.put("tieReturnsHalfOfDragonTiger", true);
			rules.put("minStakePerSpot", DragonTigerGame.MIN_STAKE);
			rules.put("stakeUnit", DragonTigerGame.STAKE_UNIT);
		}
		rules.put("maxStake", "BALANCE");
		return mapper.writeValueAsString(rules);
	}
}
