package com.voicedeal.dragontiger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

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
 * 드래곤 타이거 한 판: 자리별 차감·카드 두 장·결과·정산을 한 짧은 트랜잭션으로 처리한다(다이사이와 같은 흐름).
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class DragonTigerRoundService {

	static final String ACTION_DEAL = "DRAGON_TIGER_DEAL";
	static final String GAME_TYPE = "DRAGON_TIGER";
	static final int RULES_VERSION = 1;

	/** spot은 DragonTigerSpot 이름(DRAGON, TIGER, TIE, SUITED_TIE)이다. */
	public record BetRequest(String spot, Long stake) {
	}

	/** expectedRoundNo는 클라이언트가 알고 있는 마지막 판 번호(처음이면 0)다. */
	public record DealRequest(UUID requestId, List<BetRequest> bets, Integer expectedRoundNo) {
	}

	public record DealResponse(
			UUID requestId,
			long roundId,
			int roundNo,
			Card dragonCard,
			Card tigerCard,
			int dragonRank,
			int tigerRank,
			DragonTigerGame.Winner winner,
			boolean suitedTie,
			List<DragonTigerGame.BetResult> bets,
			long totalStake,
			long totalPayout,
			long balanceAfter) {
	}

	public record StateResponse(long balance, int lastRoundNo) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final DragonTigerRepository dragonTiger;
	private final ChipTransactionRepository transactions;
	private final DragonTigerDealer dealer;
	private final ObjectMapper mapper;

	public DragonTigerRoundService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			DragonTigerRepository dragonTiger, ChipTransactionRepository transactions, DragonTigerDealer dealer,
			ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.dragonTiger = dragonTiger;
		this.transactions = transactions;
		this.dealer = dealer;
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
	public DealResponse deal(long userId, DealRequest request) {
		List<DragonTigerGame.Bet> bets = validate(request);
		long totalStake = bets.stream().mapToLong(DragonTigerGame.Bet::stake).sum();
		String hash = RequestHash.of(ACTION_DEAL, "game=" + GAME_TYPE,
				"bets=" + bets.stream().map(bet -> bet.spot() + ":" + bet.stake()).collect(Collectors.joining(",")),
				"expectedRoundNo=" + request.expectedRoundNo());

		// 1. 사용자 잠금 후 동일 요청 확인. 성공한 요청의 재전송은 버전과 무관하게 저장된 결과를 돌려준다.
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_DEAL, hash, DealResponse.class);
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
		if (balance < totalStake) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}

		// 3. 자리마다 접수·차감 → 카드·결과 → 돌려받는 자리마다 지급 → 정산 완료 → 요청 결과 저장.
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_DEAL, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot());
		List<Long> betIds = new ArrayList<>();
		for (DragonTigerGame.Bet bet : bets) {
			long betId = dragonTiger.insertBet(roundId, seat.sessionPlayerId(), bet.spot(), bet.stake());
			betIds.add(betId);
			balance -= bet.stake();
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -bet.stake(), balance);
		}

		Card[] cards = dealer.deal();
		DragonTigerGame.Round round = DragonTigerGame.play(cards[0], cards[1], bets);
		dragonTiger.insertResult(roundId, round);

		// 진 자리는 지급 0으로 정산만 하고 거래를 만들지 않는다. 절반 반환도 지급 거래로 남긴다.
		for (int i = 0; i < bets.size(); i++) {
			DragonTigerGame.BetResult result = round.bets().get(i);
			long betId = betIds.get(i);
			dragonTiger.settleBet(betId, result.outcome(), result.payout());
			if (result.payout() > 0) {
				balance += result.payout();
				users.updateBalance(userId, balance);
				transactions.insert(userId, actionRequestId, betId, ChipTransactionType.SETTLEMENT, result.payout(),
						balance);
			}
		}
		sessions.settleRound(roundId);

		DealResponse response = new DealResponse(request.requestId(), roundId, roundNo, round.dragon(), round.tiger(),
				round.dragonRank(), round.tigerRank(), round.winner(), round.suitedTie(), round.bets(),
				round.totalStake(), round.totalPayout(), balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	private static List<DragonTigerGame.Bet> validate(DealRequest request) {
		if (request.requestId() == null || request.bets() == null || request.expectedRoundNo() == null
				|| request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, bets, expectedRoundNo가 필요합니다.");
		}
		List<DragonTigerGame.Bet> bets = new ArrayList<>();
		for (BetRequest bet : request.bets()) {
			if (bet == null || bet.spot() == null || bet.stake() == null) {
				throw ApiException.badRequest("INVALID_BET", "베팅 자리와 금액을 확인해 주세요.");
			}
			try {
				bets.add(new DragonTigerGame.Bet(DragonTigerSpot.valueOf(bet.spot()), bet.stake()));
			} catch (IllegalArgumentException e) {
				throw ApiException.badRequest("INVALID_BET", "베팅 자리와 금액을 확인해 주세요.");
			}
		}
		try {
			DragonTigerGame.validateBets(bets);
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BET",
					"자리마다 100칩 단위, 같은 자리는 한 번, 한 판 합계 100~10,000칩입니다.");
		}
		return bets;
	}

	private String rulesSnapshot() {
		Map<String, Object> odds = new LinkedHashMap<>();
		odds.put("DRAGON", 1);
		odds.put("TIGER", 1);
		odds.put("TIE", 8);
		odds.put("SUITED_TIE", 50);
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("decks", DragonTigerGame.DECKS);
		rules.put("rankOrder", "A(1) < 2 < ... < K(13)");
		rules.put("oddsExcludingStake", odds);
		rules.put("tieReturnsHalfOfDragonTiger", true);
		rules.put("minStakePerSpot", DragonTigerGame.MIN_STAKE);
		rules.put("maxTotalStake", DragonTigerGame.MAX_TOTAL_STAKE);
		rules.put("stakeUnit", DragonTigerGame.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
