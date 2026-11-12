package com.voicedeal.raccoonhunt;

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
 * 너구리 찾기 한 판: 차감·동굴 결과·정산을 한 짧은 트랜잭션으로 처리한다(공통 순서는 InstantRounds, 드래곤 타이거와 같은 흐름).
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class RaccoonHuntRoundService {

	static final String ACTION_HUNT = "RACCOON_HUNT_PLAY";
	static final String GAME_TYPE = "RACCOON_HUNT";
	static final int RULES_VERSION = 2;

	/** cave는 고른 동굴(1~3), expectedRoundNo는 클라이언트가 알고 있는 마지막 판 번호(처음이면 0)다. */
	public record HuntRequest(UUID requestId, Integer cave, Long stake, Integer expectedRoundNo) {
	}

	public record HuntResponse(
			UUID requestId,
			long roundId,
			int roundNo,
			int cave,
			long stake,
			int entryCave,
			int exitCave,
			RaccoonHuntGame.Outcome outcome,
			long payout,
			long balanceAfter) {
	}

	public record StateResponse(long balance, int lastRoundNo) {
	}

	private final UserRepository users;
	private final GameSessionRepository sessions;
	private final InstantRounds rounds;
	private final RaccoonHuntRepository raccoonHunt;
	private final RaccoonHuntBurrow burrow;
	private final ObjectMapper mapper;
	/** game_rounds.rules_snapshot. 바뀌지 않으므로 서비스가 뜰 때 한 번 만든다. */
	private final String rulesSnapshot;

	public RaccoonHuntRoundService(UserRepository users, GameSessionRepository sessions, InstantRounds rounds,
			RaccoonHuntRepository raccoonHunt, RaccoonHuntBurrow burrow,
			ObjectMapper mapper) {
		this.users = users;
		this.sessions = sessions;
		this.rounds = rounds;
		this.raccoonHunt = raccoonHunt;
		this.burrow = burrow;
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
	public HuntResponse hunt(long userId, HuntRequest request) {
		validate(request);
		int cave = request.cave();
		long stake = request.stake();
		String hash = RequestHash.of(ACTION_HUNT, "game=" + GAME_TYPE, "cave=" + cave, "stake=" + stake,
				"expectedRoundNo=" + request.expectedRoundNo());

		var round = new InstantRounds.Request(request.requestId(), ACTION_HUNT, GAME_TYPE, hash,
				request.expectedRoundNo(), stake, rulesSnapshot);
		return rounds.play(userId, round, HuntResponse.class, () -> {
			int[] caves = burrow.run();
			RaccoonHuntGame.Round result = RaccoonHuntGame.play(cave, stake, caves[0], caves[1]);
			// 지면 지급 0으로 정산만 하고 거래를 만들지 않는다.
			return new InstantRounds.Outcome<>(
					List.of(new InstantRounds.Bet(RaccoonHuntRepository.target(cave), stake, result.outcome().name(),
							result.payout())),
					roundId -> raccoonHunt.insertResult(roundId, result),
					(roundId, roundNo, balance) -> new HuntResponse(request.requestId(), roundId, roundNo, cave, stake,
							result.entryCave(), result.exitCave(), result.outcome(), result.payout(), balance));
		});
	}

	private static void validate(HuntRequest request) {
		if (request.requestId() == null || request.cave() == null || request.stake() == null
				|| request.expectedRoundNo() == null || request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, cave, stake, expectedRoundNo가 필요합니다.");
		}
		try {
			RaccoonHuntGame.validate(request.cave(), request.stake());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BET", "동굴은 1~3번, 금액은 100칩 이상 100칩 단위입니다.");
		}
	}

	private static String rulesSnapshot(ObjectMapper mapper) {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("caves", RaccoonHuntGame.CAVES);
		rules.put("payoutIncludingStake", "2.9x");
		rules.put("minStake", RaccoonHuntGame.MIN_STAKE);
		rules.put("maxStake", "BALANCE");
		rules.put("stakeUnit", RaccoonHuntGame.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
