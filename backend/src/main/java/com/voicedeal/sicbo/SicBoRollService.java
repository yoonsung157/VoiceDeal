package com.voicedeal.sicbo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * 다이사이 굴리기: 자리별 차감·주사위·결과·정산을 한 짧은 트랜잭션으로 처리한다(슬롯과 같은 흐름).
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class SicBoRollService {

	static final String ACTION_ROLL = "SIC_BO_ROLL";
	static final String GAME_TYPE = "SIC_BO";
	static final int RULES_VERSION = 2;

	/** spot은 SicBoSpot 이름(예: BIG, TOTAL_10, PAIR_25)이다. */
	public record BetRequest(String spot, Long stake) {
	}

	/** expectedRoundNo는 클라이언트가 알고 있는 마지막 판 번호(처음이면 0)다. */
	public record RollRequest(UUID requestId, List<BetRequest> bets, Integer expectedRoundNo) {
	}

	public record RollResponse(
			UUID requestId,
			long roundId,
			int roundNo,
			List<Integer> dice,
			int total,
			boolean triple,
			List<SicBoGame.BetResult> bets,
			long totalStake,
			long totalPayout,
			long balanceAfter) {
	}

	public record StateResponse(long balance, int lastRoundNo) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final SicBoRepository sicBo;
	private final ChipTransactionRepository transactions;
	private final SicBoDice dice;
	private final ObjectMapper mapper;

	public SicBoRollService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			SicBoRepository sicBo, ChipTransactionRepository transactions, SicBoDice dice, ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.sicBo = sicBo;
		this.transactions = transactions;
		this.dice = dice;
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
	public RollResponse roll(long userId, RollRequest request) {
		List<SicBoGame.Bet> bets = validate(request);
		long totalStake = bets.stream().mapToLong(SicBoGame.Bet::stake).sum();
		// 같은 베팅을 순서만 바꿔 다시 보내도 같은 요청으로 보도록 자리 순으로 정렬해 해시한다(룰렛과 같음, 2026-11-11 점검 ⑭).
		String hash = RequestHash.of(ACTION_ROLL, "game=" + GAME_TYPE,
				"bets=" + bets.stream().map(bet -> bet.spot() + ":" + bet.stake()).sorted().collect(Collectors.joining(",")),
				"expectedRoundNo=" + request.expectedRoundNo());

		// 1. 사용자 잠금 후 동일 요청 확인. 성공한 요청의 재전송은 버전과 무관하게 저장된 결과를 돌려준다.
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_ROLL, hash, RollResponse.class);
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

		// 3. 자리마다 접수·차감 → 주사위·결과 → 이긴 자리마다 지급 → 정산 완료 → 요청 결과 저장.
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_ROLL, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot());
		List<Long> betIds = new ArrayList<>();
		for (SicBoGame.Bet bet : bets) {
			long betId = sicBo.insertBet(roundId, seat.sessionPlayerId(), bet.spot(), bet.stake());
			betIds.add(betId);
			balance -= bet.stake();
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -bet.stake(), balance);
		}

		SicBoGame.Roll roll = SicBoGame.roll(dice.next(), bets);
		sicBo.insertResult(roundId, roll.dice());

		// 진 자리는 지급 0으로 정산만 하고 거래를 만들지 않는다.
		for (int i = 0; i < bets.size(); i++) {
			SicBoGame.BetResult result = roll.bets().get(i);
			long betId = betIds.get(i);
			sicBo.settleBet(betId, result.outcome(), result.payout());
			if (result.payout() > 0) {
				balance += result.payout();
				users.updateBalance(userId, balance);
				transactions.insert(userId, actionRequestId, betId, ChipTransactionType.SETTLEMENT, result.payout(),
						balance);
			}
		}
		sessions.settleRound(roundId);

		RollResponse response = new RollResponse(request.requestId(), roundId, roundNo, roll.dice(), roll.total(),
				roll.triple(), roll.bets(), roll.totalStake(), roll.totalPayout(), balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	private static List<SicBoGame.Bet> validate(RollRequest request) {
		if (request.requestId() == null || request.bets() == null || request.expectedRoundNo() == null
				|| request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, bets, expectedRoundNo가 필요합니다.");
		}
		List<SicBoGame.Bet> bets = new ArrayList<>();
		for (BetRequest bet : request.bets()) {
			if (bet == null || bet.spot() == null || bet.stake() == null) {
				throw ApiException.badRequest("INVALID_BET", "베팅 자리와 금액을 확인해 주세요.");
			}
			try {
				bets.add(new SicBoGame.Bet(SicBoSpot.valueOf(bet.spot()), bet.stake()));
			} catch (IllegalArgumentException e) {
				throw ApiException.badRequest("INVALID_BET", "베팅 자리와 금액을 확인해 주세요.");
			}
		}
		try {
			SicBoGame.validateBets(bets);
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BET",
					"자리마다 100칩 단위, 같은 자리는 한 번, 한 판 합계 100칩 이상입니다.");
		}
		return bets;
	}

	private String rulesSnapshot() {
		Map<String, Object> totalOdds = new LinkedHashMap<>();
		for (int total = 4; total <= 17; total++) {
			totalOdds.put(Integer.toString(total), SicBoSpot.totalOdds(total));
		}
		Map<String, Object> odds = new LinkedHashMap<>();
		odds.put("SMALL_BIG_ODD_EVEN", 1);
		odds.put("TOTAL", totalOdds);
		odds.put("SINGLE", List.of(1, 2, 3));
		odds.put("ANY_TRIPLE", 30);
		odds.put("TRIPLE", 180);
		odds.put("DOUBLE", 10);
		odds.put("PAIR", 5);
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("oddsExcludingStake", odds);
		rules.put("tripleLosesSmallBigOddEven", true);
		rules.put("minStakePerSpot", SicBoGame.MIN_STAKE);
		rules.put("maxTotalStake", "BALANCE");
		rules.put("stakeUnit", SicBoGame.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
