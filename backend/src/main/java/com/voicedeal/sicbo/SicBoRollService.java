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
import com.voicedeal.common.ApiException;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.game.InstantRounds;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 다이사이 굴리기: 자리별 차감·주사위·결과·정산을 한 짧은 트랜잭션으로 처리한다(공통 순서는 InstantRounds, 슬롯과 같은 흐름).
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
	private final GameSessionRepository sessions;
	private final InstantRounds rounds;
	private final SicBoRepository sicBo;
	private final SicBoDice dice;
	private final ObjectMapper mapper;
	/** game_rounds.rules_snapshot. 바뀌지 않으므로 서비스가 뜰 때 한 번 만든다. */
	private final String rulesSnapshot;

	public SicBoRollService(UserRepository users, GameSessionRepository sessions, InstantRounds rounds,
			SicBoRepository sicBo, SicBoDice dice, ObjectMapper mapper) {
		this.users = users;
		this.sessions = sessions;
		this.rounds = rounds;
		this.sicBo = sicBo;
		this.dice = dice;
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
	public RollResponse roll(long userId, RollRequest request) {
		List<SicBoGame.Bet> bets = validate(request);
		long totalStake = bets.stream().mapToLong(SicBoGame.Bet::stake).sum();
		// 같은 베팅을 순서만 바꿔 다시 보내도 같은 요청으로 보도록 자리 순으로 정렬해 해시한다(룰렛과 같음, 2026-11-11 점검 ⑭).
		String hash = RequestHash.of(ACTION_ROLL, "game=" + GAME_TYPE,
				"bets=" + bets.stream().map(bet -> bet.spot() + ":" + bet.stake()).sorted().collect(Collectors.joining(",")),
				"expectedRoundNo=" + request.expectedRoundNo());

		var round = new InstantRounds.Request(request.requestId(), ACTION_ROLL, GAME_TYPE, hash,
				request.expectedRoundNo(), totalStake, rulesSnapshot);
		return rounds.play(userId, round, RollResponse.class, () -> {
			SicBoGame.Roll roll = SicBoGame.roll(dice.next(), bets);
			// 자리마다 bets 한 줄. 진 자리는 지급 0으로 정산만 하고 거래를 만들지 않는다.
			List<InstantRounds.Bet> settled = new ArrayList<>();
			for (int i = 0; i < bets.size(); i++) {
				SicBoGame.BetResult result = roll.bets().get(i);
				settled.add(new InstantRounds.Bet(bets.get(i).spot().target(), bets.get(i).stake(),
						result.outcome().name(), result.payout()));
			}
			return new InstantRounds.Outcome<>(settled, roundId -> sicBo.insertResult(roundId, roll.dice()),
					(roundId, roundNo, balance) -> new RollResponse(request.requestId(), roundId, roundNo, roll.dice(),
							roll.total(), roll.triple(), roll.bets(), roll.totalStake(), roll.totalPayout(), balance));
		});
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

	private static String rulesSnapshot(ObjectMapper mapper) {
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
