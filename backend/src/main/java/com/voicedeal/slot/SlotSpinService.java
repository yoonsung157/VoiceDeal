package com.voicedeal.slot;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.chip.ChipService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.game.InstantRounds;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 슬롯 스핀: 차감·릴 멈춤·결과·정산을 한 짧은 트랜잭션으로 처리한다(공통 순서는 InstantRounds, 바카라와 같은 흐름).
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class SlotSpinService {

	static final String ACTION_SPIN = "SLOT_SPIN";
	static final String GAME_TYPE = "SLOT";
	static final int RULES_VERSION = 2;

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
	private final GameSessionRepository sessions;
	private final InstantRounds rounds;
	private final SlotRepository slot;
	private final SlotStops stops;
	private final ObjectMapper mapper;
	/** game_rounds.rules_snapshot. 바뀌지 않으므로 서비스가 뜰 때 한 번 만든다. */
	private final String rulesSnapshot;

	public SlotSpinService(UserRepository users, GameSessionRepository sessions, InstantRounds rounds,
			SlotRepository slot, SlotStops stops, ObjectMapper mapper) {
		this.users = users;
		this.sessions = sessions;
		this.rounds = rounds;
		this.slot = slot;
		this.stops = stops;
		this.mapper = mapper;
		this.rulesSnapshot = rulesSnapshot(mapper);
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

		var round = new InstantRounds.Request(request.requestId(), ACTION_SPIN, GAME_TYPE, hash,
				request.expectedRoundNo(), stake, rulesSnapshot);
		return rounds.play(userId, round, SpinResponse.class, () -> {
			SlotMachine.Spin spin = SlotMachine.spin(stops.next(), stake);
			// 체리 한 줄처럼 스핀 금액만 돌려받는 경우도 PUSH + SETTLEMENT로 기록한다.
			return new InstantRounds.Outcome<>(
					List.of(new InstantRounds.Bet(SlotRepository.TARGET, stake, spin.outcome().name(), spin.payout())),
					roundId -> slot.insertResult(roundId, mapper.writeValueAsString(spin.stops()),
							mapper.writeValueAsString(spin.reels()), mapper.writeValueAsString(spin.lineWins()),
							spin.totalMultiplier()),
					(roundId, roundNo, balance) -> new SpinResponse(request.requestId(), roundId, roundNo, stake,
							spin.stops(), spin.reels(), spin.lineWins(), spin.totalMultiplier(), spin.outcome(),
							spin.payout(), balance));
		});
	}

	private static void validate(SpinRequest request) {
		if (request.requestId() == null || request.stake() == null || request.expectedRoundNo() == null
				|| request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, stake, expectedRoundNo가 필요합니다.");
		}
		try {
			SlotMachine.validateStake(request.stake());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_STAKE", "스핀 금액은 100칩 이상, 100칩 단위입니다.");
		}
	}

	private static String rulesSnapshot(ObjectMapper mapper) {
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
		rules.put("maxStake", "BALANCE");
		rules.put("stakeUnit", SlotMachine.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
