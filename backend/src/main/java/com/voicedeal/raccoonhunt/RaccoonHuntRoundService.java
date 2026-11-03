package com.voicedeal.raccoonhunt;

import java.util.LinkedHashMap;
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
 * 너구리 찾기 한 판: 차감·동굴 결과·정산을 한 짧은 트랜잭션으로 처리한다(드래곤 타이거와 같은 흐름).
 * 잠금 순서는 사용자 → 세션 → 라운드(새로 생성)로 통일한다.
 */
@Service
@Profile("!skeleton")
public class RaccoonHuntRoundService {

	static final String ACTION_HUNT = "RACCOON_HUNT_PLAY";
	static final String GAME_TYPE = "RACCOON_HUNT";
	static final int RULES_VERSION = 1;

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
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final RaccoonHuntRepository raccoonHunt;
	private final ChipTransactionRepository transactions;
	private final RaccoonHuntBurrow burrow;
	private final ObjectMapper mapper;

	public RaccoonHuntRoundService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			RaccoonHuntRepository raccoonHunt, ChipTransactionRepository transactions, RaccoonHuntBurrow burrow,
			ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.raccoonHunt = raccoonHunt;
		this.transactions = transactions;
		this.burrow = burrow;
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
	public HuntResponse hunt(long userId, HuntRequest request) {
		validate(request);
		int cave = request.cave();
		long stake = request.stake();
		String hash = RequestHash.of(ACTION_HUNT, "game=" + GAME_TYPE, "cave=" + cave, "stake=" + stake,
				"expectedRoundNo=" + request.expectedRoundNo());

		// 1. 사용자 잠금 후 동일 요청 확인. 성공한 요청의 재전송은 버전과 무관하게 저장된 결과를 돌려준다.
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_HUNT, hash, HuntResponse.class);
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

		// 3. 접수·차감 → 동굴 결과 → 맞히면 지급 → 정산 완료 → 요청 결과 저장.
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_HUNT, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot());
		long betId = raccoonHunt.insertBet(roundId, seat.sessionPlayerId(), cave, stake);
		balance -= stake;
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -stake, balance);

		int[] caves = burrow.run();
		RaccoonHuntGame.Round round = RaccoonHuntGame.play(cave, stake, caves[0], caves[1]);
		raccoonHunt.insertResult(roundId, round);

		// 지면 지급 0으로 정산만 하고 거래를 만들지 않는다.
		raccoonHunt.settleBet(betId, round.outcome(), round.payout());
		if (round.payout() > 0) {
			balance += round.payout();
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, betId, ChipTransactionType.SETTLEMENT, round.payout(), balance);
		}
		sessions.settleRound(roundId);

		HuntResponse response = new HuntResponse(request.requestId(), roundId, roundNo, cave, stake, round.entryCave(),
				round.exitCave(), round.outcome(), round.payout(), balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	private static void validate(HuntRequest request) {
		if (request.requestId() == null || request.cave() == null || request.stake() == null
				|| request.expectedRoundNo() == null || request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, cave, stake, expectedRoundNo가 필요합니다.");
		}
		try {
			RaccoonHuntGame.validate(request.cave(), request.stake());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_BET", "동굴은 1~3번, 금액은 100칩 단위로 100~10,000칩입니다.");
		}
	}

	private String rulesSnapshot() {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("caves", RaccoonHuntGame.CAVES);
		rules.put("payoutIncludingStake", "2.9x");
		rules.put("minStake", RaccoonHuntGame.MIN_STAKE);
		rules.put("maxStake", RaccoonHuntGame.MAX_STAKE);
		rules.put("stakeUnit", RaccoonHuntGame.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
