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
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.dragontiger.DragonTigerGame;
import com.voicedeal.dragontiger.DragonTigerRepository;
import com.voicedeal.dragontiger.DragonTigerSpot;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 바카라(스퀴즈)·드래곤타이거(스퀴즈) 한 판(2026-11-04). 공유 판이 아니라 혼자 하는 판이라 너구리 찾기처럼 한 요청에서
 * 차감·카드 배분·결과·정산을 한 짧은 트랜잭션으로 끝낸다. 판이 끝난 뒤 고를 것이 없으므로 화면이 카드를 조이는 동안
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
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final BaccaratRepository baccarat;
	private final DragonTigerRepository dragonTiger;
	private final ChipTransactionRepository transactions;
	private final SqueezeDeck deck;
	private final ObjectMapper mapper;

	public SqueezeService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			BaccaratRepository baccarat, DragonTigerRepository dragonTiger, ChipTransactionRepository transactions,
			SqueezeDeck deck, ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.baccarat = baccarat;
		this.dragonTiger = dragonTiger;
		this.transactions = transactions;
		this.deck = deck;
		this.mapper = mapper;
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

	/** 판을 열기 전 공통 검사를 마친 상태. */
	private record Opened(long actionRequestId, long roundId, int roundNo, long sessionPlayerId, long balance) {
	}

	/**
	 * 사용자를 잠그고 같은 요청이 아님을 확인한 뒤에 부른다: 세션 잠금·판 번호·잔액 검사 → 요청 시작·판 생성.
	 * 실패하면 아무것도 바꾸지 않는다.
	 */
	private Opened open(long userId, long balance, UUID requestId, String gameType, String action, String hash,
			int expectedRoundNo, long totalStake) {
		sessions.requireNotSeatedInSevenPoker(userId);
		GameSessionRepository.Seat seat = sessions.findOpenSeat(userId, gameType)
				.orElseGet(() -> sessions.createSession(userId, gameType));
		sessions.lockSession(seat.sessionId());
		int lastRoundNo = sessions.lastRoundNo(seat.sessionId());
		if (lastRoundNo != expectedRoundNo) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}
		if (balance < totalStake) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}
		long actionRequestId = requests.begin(userId, requestId, action, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot(gameType));
		return new Opened(actionRequestId, roundId, roundNo, seat.sessionPlayerId(), balance);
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
		long locked = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_BACCARAT, hash, BaccaratResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Opened open = open(userId, locked, request.requestId(), BACCARAT, ACTION_BACCARAT, hash, request.expectedRoundNo(),
				stake);

		long betId = baccarat.insertBet(open.roundId(), open.sessionPlayerId(), request.target(), stake);
		long balance = open.balance() - stake;
		users.updateBalance(userId, balance);
		transactions.insert(userId, open.actionRequestId(), betId, ChipTransactionType.BET_DEBIT, -stake, balance);

		BaccaratResult result = BaccaratGame.play(deck.shuffle());
		baccarat.insertResult(open.roundId(), mapper.writeValueAsString(result.playerCards()),
				mapper.writeValueAsString(result.bankerCards()), result);
		Settlement settlement = BaccaratSettlement.settle(request.target(), stake, result.winner());
		baccarat.settleBet(betId, settlement);
		// 지면 지급 0으로 정산만 하고 거래를 만들지 않는다. 무승부 원금 반환은 SETTLEMENT로 남긴다.
		if (settlement.payoutAmount() > 0) {
			balance += settlement.payoutAmount();
			users.updateBalance(userId, balance);
			transactions.insert(userId, open.actionRequestId(), betId, ChipTransactionType.SETTLEMENT,
					settlement.payoutAmount(), balance);
		}
		sessions.settleRound(open.roundId());

		BaccaratResponse response = new BaccaratResponse(request.requestId(), open.roundId(), open.roundNo(),
				request.target(), stake, result.playerCards(), result.bankerCards(), result.playerScore(),
				result.bankerScore(), result.winner(), settlement.outcome().name(), settlement.payoutAmount(), balance,
				SqueezeCard.baccarat(request.target(), result));
		requests.complete(open.actionRequestId(), response);
		return response;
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
		long locked = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_DRAGON_TIGER, hash, DragonTigerResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Opened open = open(userId, locked, request.requestId(), DRAGON_TIGER, ACTION_DRAGON_TIGER, hash,
				request.expectedRoundNo(), totalStake);

		long balance = open.balance();
		Map<DragonTigerSpot, Long> betIds = new LinkedHashMap<>();
		for (DragonTigerGame.Bet bet : bets) {
			long betId = dragonTiger.insertBet(open.roundId(), open.sessionPlayerId(), bet.spot(), bet.stake());
			betIds.put(bet.spot(), betId);
			balance -= bet.stake();
			users.updateBalance(userId, balance);
			transactions.insert(userId, open.actionRequestId(), betId, ChipTransactionType.BET_DEBIT, -bet.stake(), balance);
		}

		CardSource cards = deck.shuffle();
		Card dragon = cards.draw();
		Card tiger = cards.draw();
		DragonTigerGame.Round round = DragonTigerGame.play(dragon, tiger, bets);
		dragonTiger.insertResult(open.roundId(), round);
		for (DragonTigerGame.BetResult result : round.bets()) {
			long betId = betIds.get(result.spot());
			dragonTiger.settleBet(betId, result.outcome(), result.payout());
			if (result.payout() > 0) {
				balance += result.payout();
				users.updateBalance(userId, balance);
				transactions.insert(userId, open.actionRequestId(), betId, ChipTransactionType.SETTLEMENT, result.payout(),
						balance);
			}
		}
		sessions.settleRound(open.roundId());

		long dragonStake = stakeOn(bets, DragonTigerSpot.DRAGON);
		long tigerStake = stakeOn(bets, DragonTigerSpot.TIGER);
		DragonTigerResponse response = new DragonTigerResponse(request.requestId(), open.roundId(), open.roundNo(), dragon,
				tiger, round.dragonRank(), round.tigerRank(), round.winner(), round.suitedTie(), round.bets(),
				round.totalStake(), round.totalPayout(), balance, SqueezeCard.dragonTiger(dragonStake, tigerStake));
		requests.complete(open.actionRequestId(), response);
		return response;
	}

	private static long stakeOn(List<DragonTigerGame.Bet> bets, DragonTigerSpot spot) {
		return bets.stream().filter(bet -> bet.spot() == spot).mapToLong(DragonTigerGame.Bet::stake).sum();
	}

	private String rulesSnapshot(String gameType) {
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
