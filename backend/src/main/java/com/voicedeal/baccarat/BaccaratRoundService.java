package com.voicedeal.baccarat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.card.Card;
import com.voicedeal.chip.ChipService;
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 바카라 게임 시작: 베팅 접수·차감·카드 배분·결과·정산을 한 짧은 트랜잭션으로 처리한다.
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class BaccaratRoundService {

	static final String ACTION_START = "BACCARAT_START";
	static final String GAME_TYPE = "BACCARAT";
	static final int RULES_VERSION = 1;

	/** expectedRoundNo는 클라이언트가 알고 있는 마지막 판 번호(처음이면 0)다. */
	public record StartRoundRequest(UUID requestId, BaccaratSide target, Long stake, Integer expectedRoundNo) {
	}

	public record RoundResponse(
			UUID requestId,
			long roundId,
			int roundNo,
			BaccaratSide target,
			long stake,
			List<Card> playerCards,
			List<Card> bankerCards,
			int playerScore,
			int bankerScore,
			BaccaratSide winner,
			BetOutcome outcome,
			long payout,
			long balanceAfter) {
	}

	public record StateResponse(long balance, int lastRoundNo) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final BaccaratRepository baccarat;
	private final ChipTransactionRepository transactions;
	private final CardSourceFactory cards;
	private final ObjectMapper mapper;

	public BaccaratRoundService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			BaccaratRepository baccarat, ChipTransactionRepository transactions, CardSourceFactory cards,
			ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.baccarat = baccarat;
		this.transactions = transactions;
		this.cards = cards;
		this.mapper = mapper;
	}

	@Transactional(readOnly = true)
	public StateResponse state(long userId) {
		long balance = users.findBalance(userId).orElseThrow(ChipService::userNotFound);
		int lastRoundNo = sessions.findOpenSeat(userId, GAME_TYPE).map(seat -> sessions.lastRoundNo(seat.sessionId()))
				.orElse(0);
		return new StateResponse(balance, lastRoundNo);
	}

	@Transactional
	public RoundResponse start(long userId, StartRoundRequest request) {
		validate(request);
		long stake = request.stake();
		String hash = RequestHash.of(ACTION_START, "game=" + GAME_TYPE, "target=" + request.target(), "stake=" + stake,
				"expectedRoundNo=" + request.expectedRoundNo());

		// 1. 사용자 잠금 후 동일 요청 확인. 성공한 요청의 재전송은 버전과 무관하게 저장된 결과를 돌려준다.
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_START, hash, RoundResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		sessions.requireNotSeatedInSevenPoker(userId);

		// 2. 새 요청: 세션 잠금 후 상태 버전·잔액 검증. 실패하면 아무것도 바꾸지 않는다.
		GameSessionRepository.Seat seat = sessions.findOpenSeat(userId, GAME_TYPE)
				.orElseGet(() -> sessions.createSession(userId, GAME_TYPE));
		sessions.lockSession(seat.sessionId());
		int lastRoundNo = sessions.lastRoundNo(seat.sessionId());
		if (lastRoundNo != request.expectedRoundNo()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}
		if (balance < stake) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}

		// 3. 접수·차감 → 배분·결과 → 지급 → 정산 완료 → 요청 결과 저장.
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_START, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot());
		long betId = baccarat.insertBet(roundId, seat.sessionPlayerId(), request.target(), stake);
		balance -= stake;
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -stake, balance);

		BaccaratResult result = BaccaratGame.play(cards.newRound());
		baccarat.insertResult(roundId, mapper.writeValueAsString(result.playerCards()),
				mapper.writeValueAsString(result.bankerCards()), result);

		Settlement settlement = BaccaratSettlement.settle(request.target(), stake, result.winner());
		baccarat.settleBet(betId, settlement);
		// 미적중 지급액 0은 거래를 만들지 않는다. 무승부 원금 반환은 PUSH + SETTLEMENT로 기록한다.
		if (settlement.payoutAmount() > 0) {
			balance += settlement.payoutAmount();
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, betId, ChipTransactionType.SETTLEMENT,
					settlement.payoutAmount(), balance);
		}
		sessions.settleRound(roundId);

		RoundResponse response = new RoundResponse(request.requestId(), roundId, roundNo, request.target(), stake,
				result.playerCards(), result.bankerCards(), result.playerScore(), result.bankerScore(), result.winner(),
				settlement.outcome(), settlement.payoutAmount(), balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	private static void validate(StartRoundRequest request) {
		if (request.requestId() == null || request.target() == null || request.stake() == null
				|| request.expectedRoundNo() == null || request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, target, stake, expectedRoundNo가 필요합니다.");
		}
		try {
			BaccaratSettlement.validateStake(request.stake());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_STAKE", "베팅 금액은 100~10,000칩, 100칩 단위입니다.");
		}
	}

	private String rulesSnapshot() {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("payoutIncludingStake", Map.of("PLAYER", "2", "BANKER", "1.95", "TIE", "9"));
		rules.put("tieRefundsPlayerAndBanker", true);
		rules.put("minStake", BaccaratSettlement.MIN_STAKE);
		rules.put("maxStake", BaccaratSettlement.MAX_STAKE);
		rules.put("stakeUnit", BaccaratSettlement.STAKE_UNIT);
		rules.put("deckPolicy", Map.of("decks", BaccaratGame.DECKS, "reshuffle", "EVERY_ROUND"));
		return mapper.writeValueAsString(rules);
	}
}
