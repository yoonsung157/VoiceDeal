package com.voicedeal.slot;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
 * 슬롯 스핀: 차감·릴 멈춤·결과·정산을 한 짧은 트랜잭션으로 처리한다(바카라와 같은 흐름).
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class SlotSpinService {

	static final String ACTION_SPIN = "SLOT_SPIN";
	static final String GAME_TYPE = "SLOT";
	static final int RULES_VERSION = 1;

	/** expectedRoundNo는 클라이언트가 알고 있는 마지막 스핀 번호(처음이면 0)다. */
	public record SpinRequest(UUID requestId, Long stake, Integer expectedRoundNo) {
	}

	public record SpinResponse(
			UUID requestId,
			long roundId,
			int roundNo,
			long stake,
			List<Integer> stops,
			List<List<SlotSymbol>> reels,
			List<SlotMachine.LineWin> lineWins,
			int totalMultiplier,
			SlotMachine.Outcome outcome,
			long payout,
			long balanceAfter) {
	}

	public record StateResponse(long balance, int lastRoundNo) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final SlotRepository slot;
	private final ChipTransactionRepository transactions;
	private final SlotStops stops;
	private final ObjectMapper mapper;

	public SlotSpinService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			SlotRepository slot, ChipTransactionRepository transactions, SlotStops stops, ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.slot = slot;
		this.transactions = transactions;
		this.stops = stops;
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
		validate(request);
		long stake = request.stake();
		String hash = RequestHash.of(ACTION_SPIN, "game=" + GAME_TYPE, "stake=" + stake,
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
		if (balance < stake) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}

		// 3. 접수·차감 → 릴 멈춤·결과 → 지급 → 정산 완료 → 요청 결과 저장.
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_SPIN, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot());
		long betId = slot.insertBet(roundId, seat.sessionPlayerId(), stake);
		balance -= stake;
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -stake, balance);

		SlotMachine.Spin spin = SlotMachine.spin(stops.next(), stake);
		slot.insertResult(roundId, mapper.writeValueAsString(spin.stops()), mapper.writeValueAsString(spin.reels()),
				mapper.writeValueAsString(spin.lineWins()), spin.totalMultiplier());

		slot.settleBet(betId, spin.outcome(), spin.payout());
		// 지급 0은 거래를 만들지 않는다. 체리 한 줄처럼 스핀 금액만 돌려받는 경우도 PUSH + SETTLEMENT로 기록한다.
		if (spin.payout() > 0) {
			balance += spin.payout();
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, betId, ChipTransactionType.SETTLEMENT, spin.payout(), balance);
		}
		sessions.settleRound(roundId);

		SpinResponse response = new SpinResponse(request.requestId(), roundId, roundNo, stake, spin.stops(),
				spin.reels(), spin.lineWins(), spin.totalMultiplier(), spin.outcome(), spin.payout(), balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	private static void validate(SpinRequest request) {
		if (request.requestId() == null || request.stake() == null || request.expectedRoundNo() == null
				|| request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, stake, expectedRoundNo가 필요합니다.");
		}
		try {
			SlotMachine.validateStake(request.stake());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_STAKE", "스핀 금액은 100~10,000칩, 100칩 단위입니다.");
		}
	}

	private String rulesSnapshot() {
		Map<String, Object> linePays = new LinkedHashMap<>();
		for (SlotSymbol symbol : SlotSymbol.values()) {
			linePays.put(symbol.name(), symbol.linePay());
		}
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("lines", List.of(PayLine.values()));
		rules.put("linePayIncludingStake", linePays);
		rules.put("wild", SlotSymbol.WILD.name());
		rules.put("reel", SlotMachine.REEL);
		rules.put("minStake", SlotMachine.MIN_STAKE);
		rules.put("maxStake", SlotMachine.MAX_STAKE);
		rules.put("stakeUnit", SlotMachine.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
