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
import com.voicedeal.common.ApiException;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.game.InstantRounds;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 룰렛 한 판: 차감·결과 숫자·정산을 한 짧은 트랜잭션으로 처리한다(공통 순서는 InstantRounds, 슬롯과 같은 흐름).
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class RouletteSpinService {

	static final String ACTION_SPIN = "ROULETTE_SPIN";
	static final String GAME_TYPE = "ROULETTE";
	static final int RULES_VERSION = 2;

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
	private final GameSessionRepository sessions;
	private final InstantRounds rounds;
	private final RouletteRepository roulette;
	private final RouletteNumbers numbers;
	private final ObjectMapper mapper;
	/** game_rounds.rules_snapshot. 바뀌지 않으므로 서비스가 뜰 때 한 번 만든다. */
	private final String rulesSnapshot;

	public RouletteSpinService(UserRepository users, GameSessionRepository sessions, InstantRounds rounds,
			RouletteRepository roulette, RouletteNumbers numbers, ObjectMapper mapper) {
		this.users = users;
		this.sessions = sessions;
		this.rounds = rounds;
		this.roulette = roulette;
		this.numbers = numbers;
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
		long total = validate(request);
		// 자리 순서만 다른 같은 요청이 같은 해시가 되도록 자리 이름순으로 정리한다.
		String betsKey = request.bets().stream().sorted(Comparator.comparing(RouletteWheel.Bet::spot))
				.map(bet -> bet.spot() + ":" + bet.amount()).collect(Collectors.joining(","));
		String hash = RequestHash.of(ACTION_SPIN, "game=" + GAME_TYPE, "bets=" + betsKey,
				"expectedRoundNo=" + request.expectedRoundNo());
		var round = new InstantRounds.Request(request.requestId(), ACTION_SPIN, GAME_TYPE, hash,
				request.expectedRoundNo(), total, rulesSnapshot);
		return rounds.play(userId, round, SpinResponse.class, () -> {
			RouletteWheel.Spin spin = RouletteWheel.spin(numbers.next(), request.bets());
			// 여러 자리는 합계 하나로 bets 한 줄. 일부만 돌려받는 판(빨강·검정 동시 등)도 SETTLEMENT로 기록한다.
			return new InstantRounds.Outcome<>(
					List.of(new InstantRounds.Bet(RouletteRepository.TARGET, total, spin.outcome().name(), spin.payout())),
					roundId -> roulette.insertResult(roundId, spin.number(), mapper.writeValueAsString(spin.bets()),
							spin.payout()),
					(roundId, roundNo, balance) -> new SpinResponse(request.requestId(), roundId, roundNo, spin.number(),
							spin.color(), spin.bets(), spin.total(), spin.outcome(), spin.payout(), balance));
		});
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
					"베팅은 자리마다 100칩 단위, 한 판 합계 100칩 이상이고 같은 자리는 한 번만 걸 수 있습니다.");
		}
	}

	private static String rulesSnapshot(ObjectMapper mapper) {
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
		rules.put("maxTotal", "BALANCE");
		rules.put("stakeUnit", RouletteWheel.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
