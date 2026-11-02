package com.voicedeal.roulette;

import java.util.Comparator;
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
 * 룰렛 한 판: 차감·결과 숫자·정산을 한 짧은 트랜잭션으로 처리한다(슬롯과 같은 흐름).
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class RouletteSpinService {

	static final String ACTION_SPIN = "ROULETTE_SPIN";
	static final String GAME_TYPE = "ROULETTE";
	static final int RULES_VERSION = 1;

	/** expectedRoundNo는 클라이언트가 알고 있는 마지막 판 번호(처음이면 0)다. */
	public record SpinRequest(UUID requestId, List<RouletteWheel.Bet> bets, Integer expectedRoundNo) {
	}

	public record SpinResponse(
			UUID requestId,
			long roundId,
			int roundNo,
			int number,
			String color,
			List<RouletteWheel.BetResult> bets,
			long total,
			RouletteWheel.Outcome outcome,
			long payout,
			long balanceAfter) {
	}

	public record StateResponse(long balance, int lastRoundNo) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final RouletteRepository roulette;
	private final ChipTransactionRepository transactions;
	private final RouletteNumbers numbers;
	private final ObjectMapper mapper;

	public RouletteSpinService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			RouletteRepository roulette, ChipTransactionRepository transactions, RouletteNumbers numbers,
			ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.roulette = roulette;
		this.transactions = transactions;
		this.numbers = numbers;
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
	public SpinResponse spin(long userId, SpinRequest request) {
		long total = validate(request);
		// 자리 순서만 다른 같은 요청이 같은 해시가 되도록 자리 이름순으로 정리한다.
		String betsKey = request.bets().stream().sorted(Comparator.comparing(RouletteWheel.Bet::spot))
				.map(bet -> bet.spot() + ":" + bet.amount()).collect(Collectors.joining(","));
		String hash = RequestHash.of(ACTION_SPIN, "game=" + GAME_TYPE, "bets=" + betsKey,
				"expectedRoundNo=" + request.expectedRoundNo());

		// 1. 사용자 잠금 후 동일 요청 확인. 성공한 요청의 재전송은 버전과 무관하게 저장된 결과를 돌려준다.
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_SPIN, hash, SpinResponse.class);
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
		if (balance < total) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}

		// 3. 접수·차감 → 결과 숫자 → 지급 → 정산 완료 → 요청 결과 저장.
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_SPIN, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot());
		long betId = roulette.insertBet(roundId, seat.sessionPlayerId(), total);
		balance -= total;
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -total, balance);

		RouletteWheel.Spin spin = RouletteWheel.spin(numbers.next(), request.bets());
		roulette.insertResult(roundId, spin.number(), mapper.writeValueAsString(spin.bets()), spin.payout());

		roulette.settleBet(betId, spin.outcome(), spin.payout());
		// 지급 0은 거래를 만들지 않는다. 일부만 돌려받는 판(빨강·검정 동시 등)도 SETTLEMENT로 기록한다.
		if (spin.payout() > 0) {
			balance += spin.payout();
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, betId, ChipTransactionType.SETTLEMENT, spin.payout(), balance);
		}
		sessions.settleRound(roundId);

		SpinResponse response = new SpinResponse(request.requestId(), roundId, roundNo, spin.number(), spin.color(),
				spin.bets(), spin.total(), spin.outcome(), spin.payout(), balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	private static long validate(SpinRequest request) {
		if (request.requestId() == null || request.bets() == null || request.expectedRoundNo() == null
				|| request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, bets, expectedRoundNo가 필요합니다.");
		}
		try {
			return RouletteWheel.validate(request.bets());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BETS",
					"베팅은 자리마다 100칩 단위, 한 판 합계 100~10,000칩이고 같은 자리는 한 번만 걸 수 있습니다.");
		}
	}

	private String rulesSnapshot() {
		Map<String, Object> payouts = new LinkedHashMap<>();
		payouts.put("STRAIGHT", 36);
		payouts.put("EVEN_MONEY", 2);
		payouts.put("DOZEN_COLUMN", 3);
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("wheel", "EUROPEAN");
		rules.put("pockets", RouletteWheel.POCKETS);
		rules.put("payoutIncludingStake", payouts);
		rules.put("zeroLosesOutsideBets", true);
		rules.put("minTotal", RouletteWheel.MIN_TOTAL);
		rules.put("maxTotal", RouletteWheel.MAX_TOTAL);
		rules.put("stakeUnit", RouletteWheel.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
