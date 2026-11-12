package com.voicedeal.blackjack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.blackjack.BlackjackSettlement.HandResult;
import com.voicedeal.card.Card;
import com.voicedeal.card.CardStack;
import com.voicedeal.chip.ChipLedger;
import com.voicedeal.chip.ChipService;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 블랙잭 한 판을 여러 요청(시작 → 보험 → 히트·스탠드·더블·스플릿)으로 진행한다.
 * 요청마다 사용자 → 세션 → 라운드 순으로 잠그고, 판 버전이 클라이언트가 본 것과 같을 때만 처리한다.
 * 추가로 거는 금액(보험·더블·스플릿)은 각각 bets 행과 차감 거래를 만들고, 정산 때 베팅마다 지급 거래를 만든다.
 */
@Service
@Profile("!skeleton")
public class BlackjackService {

	static final String ACTION_START = "BLACKJACK_START";
	static final String ACTION_PLAY = "BLACKJACK_ACTION";
	static final String ACTION_TIMEOUT = "BLACKJACK_TIMEOUT";
	/** 마지막 행동 뒤 이만큼 지나면 다음 상태 조회·새 판 시작·충전 때 판을 끝낸다. */
	static final int IDLE_HOURS = 3;
	static final String GAME_TYPE = "BLACKJACK";
	static final int RULES_VERSION = 2;

	/** expectedRoundNo는 클라이언트가 알고 있는 마지막 판 번호(처음이면 0)다. */
	public record StartRequest(UUID requestId, Long stake, Integer expectedRoundNo) {
	}

	/** expectedVersion은 클라이언트가 마지막으로 받은 판 버전이다. */
	public record ActionRequest(UUID requestId, BlackjackAction action, Long expectedVersion) {
	}

	/** outcome·payout은 정산 뒤에만 채운다. */
	public record HandView(List<Card> cards, long stake, int total, boolean soft, boolean blackjack, boolean bust,
			boolean doubled, boolean done, HandOutcome outcome, Long payout) {
	}

	/**
	 * 응답에 내보내는 공개 정보. 숨은 홀카드와 남은 카드는 넣지 않는다.
	 * dealerTotal은 보이는 카드만의 점수이며, totalStake·totalPayout은 정산 뒤에만 채운다.
	 */
	public record RoundView(UUID requestId, long roundId, int roundNo, long version, BlackjackRound.Phase phase,
			long baseStake, long insuranceStake, List<HandView> hands, int activeHand, List<Card> dealerCards,
			int dealerTotal, boolean holeHidden, Set<BlackjackAction> allowedActions, Long totalStake,
			Long totalPayout, long balanceAfter) {
	}

	/** round는 이 사용자의 가장 최근 판(진행 중이면 이어서 할 판). 없으면 null. */
	public record StateResponse(long balance, int lastRoundNo, RoundView round) {
	}

	/** blackjack_rounds.state에 저장하는 서버 전용 상태. */
	record Stored(BlackjackRound.State round, List<Card> shoe) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final BlackjackRepository blackjack;
	private final ChipLedger ledger;
	private final BlackjackShoeFactory shoes;
	private final ObjectMapper mapper;
	/** game_rounds.rules_snapshot. 바뀌지 않으므로 서비스가 뜰 때 한 번 만든다. */
	private final String rulesSnapshot;

	public BlackjackService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			BlackjackRepository blackjack, ChipLedger ledger, BlackjackShoeFactory shoes,
			ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.blackjack = blackjack;
		this.ledger = ledger;
		this.shoes = shoes;
		this.mapper = mapper;
		this.rulesSnapshot = rulesSnapshot(mapper);
	}

	/** 오래 방치된 판을 먼저 끝내야 하므로 조회도 사용자 행을 잠근다. */
	@Transactional
	public StateResponse state(long userId) {
		long balance = closeIdleRound(userId, users.lockBalance(userId).orElseThrow(ChipService::userNotFound));
		var seat = sessions.findOpenSeat(userId, GAME_TYPE);
		if (seat.isEmpty()) {
			return new StateResponse(balance, 0, null);
		}
		long sessionId = seat.get().sessionId();
		RoundView latest = sessions.latestRoundId(sessionId)
				.flatMap(sessions::findRound)
				.map(row -> view(null, row.id(), row.roundNo(), row.version(),
						BlackjackRound.restore(load(row.id()).round()), balance))
				.orElse(null);
		return new StateResponse(balance, sessions.lastRoundNo(sessionId), latest);
	}

	@Transactional
	public RoundView start(long userId, StartRequest request) {
		validate(request);
		long stake = request.stake();
		String hash = RequestHash.of(ACTION_START, "game=" + GAME_TYPE, "stake=" + stake,
				"expectedRoundNo=" + request.expectedRoundNo());

		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_START, hash, RoundView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		sessions.requireNotSeatedInSevenPoker(userId);
		balance = closeIdleRound(userId, balance);

		GameSessionRepository.Seat seat = sessions.findOpenSeat(userId, GAME_TYPE)
				.orElseGet(() -> sessions.createSession(userId, GAME_TYPE));
		sessions.lockSession(seat.sessionId());
		if (sessions.inProgressRoundId(seat.sessionId()).isPresent()) {
			throw ApiException.conflict("ROUND_IN_PROGRESS", "진행 중인 판을 먼저 끝내 주세요.");
		}
		int lastRoundNo = sessions.lastRoundNo(seat.sessionId());
		if (lastRoundNo != request.expectedRoundNo()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}
		if (balance < stake) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_START, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot);
		balance = debit(userId, actionRequestId, roundId, seat.sessionPlayerId(), "HAND_1", stake, balance);

		CardStack shoe = new CardStack(shoes.newShoe());
		BlackjackRound round = BlackjackRound.deal(stake, shoe);
		blackjack.insertState(roundId, round.phase(), json(round, shoe));
		long version = 0;
		if (round.phase() == BlackjackRound.Phase.SETTLED) {
			balance = settle(userId, actionRequestId, roundId, round, balance);
			version++;
		}

		RoundView response = view(request.requestId(), roundId, roundNo, version, round, balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	@Transactional
	public RoundView act(long userId, long roundId, ActionRequest request) {
		validate(request);
		BlackjackAction action = request.action();
		String hash = RequestHash.of(ACTION_PLAY, "round=" + roundId, "action=" + action,
				"expectedVersion=" + request.expectedVersion());

		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_PLAY, hash, RoundView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}

		GameSessionRepository.Seat seat = sessions.findOpenSeat(userId, GAME_TYPE).orElseThrow(BlackjackService::roundNotFound);
		sessions.lockSession(seat.sessionId());
		GameSessionRepository.Round row = sessions.lockRound(roundId)
				.filter(found -> found.sessionId() == seat.sessionId())
				.orElseThrow(BlackjackService::roundNotFound);
		if (!"IN_PROGRESS".equals(row.status())) {
			throw ApiException.conflict("ROUND_FINISHED", "이미 끝난 판입니다.");
		}
		if (row.version() != request.expectedVersion()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}

		Stored stored = load(roundId);
		BlackjackRound round = BlackjackRound.restore(stored.round());
		if (!round.allowedActions().contains(action)) {
			throw ApiException.conflict("ACTION_NOT_ALLOWED", "지금은 할 수 없는 행동입니다.");
		}
		long cost = switch (action) {
			case INSURE -> BlackjackRules.insuranceAmount(round.baseStake());
			case DOUBLE, SPLIT -> round.baseStake();
			default -> 0;
		};
		if (balance < cost) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_PLAY, hash);
		String extraTarget = switch (action) {
			case INSURE -> "INSURANCE";
			case DOUBLE -> "DOUBLE_" + (round.activeHand() + 1);
			case SPLIT -> "HAND_2";
			default -> null;
		};
		if (extraTarget != null) {
			balance = debit(userId, actionRequestId, roundId, seat.sessionPlayerId(), extraTarget, cost, balance);
		}

		CardStack shoe = new CardStack(stored.shoe());
		switch (action) {
			case INSURE -> round.insure(true);
			case DECLINE_INSURANCE -> round.insure(false);
			case HIT -> round.hit(shoe);
			case STAND -> round.stand(shoe);
			case DOUBLE -> round.doubleDown(shoe);
			case SPLIT -> round.split(shoe);
		}
		blackjack.updateState(roundId, round.phase(), json(round, shoe));
		if (round.phase() == BlackjackRound.Phase.SETTLED) {
			balance = settle(userId, actionRequestId, roundId, round, balance);
		}
		else {
			sessions.bumpVersion(roundId);
		}

		RoundView response = view(request.requestId(), roundId, row.roundNo(), row.version() + 1, round, balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	/**
	 * 마지막 행동 뒤 {@link #IDLE_HOURS}시간이 지난 진행 중인 판을 보험 거절·남은 손 스탠드로 끝내고 평소처럼 정산한다.
	 * 원금을 돌려주지 않고 스탠드로 끝내므로 나쁜 패를 받고 기다려서 이득을 볼 수 없다.
	 * 사용자 행을 잠근 상태에서 호출하며, 정산 뒤 잔액을 돌려준다. 판 안의 행동(act)은 시간이 지났어도 그대로 처리한다.
	 */
	public long closeIdleRound(long userId, long balance) {
		var seat = sessions.findOpenSeat(userId, GAME_TYPE);
		if (seat.isEmpty()) {
			return balance;
		}
		sessions.lockSession(seat.get().sessionId());
		var idle = blackjack.idleRoundId(seat.get().sessionId(), IDLE_HOURS);
		if (idle.isEmpty()) {
			return balance;
		}
		long roundId = idle.get();
		GameSessionRepository.Round row = sessions.lockRound(roundId).orElseThrow(BlackjackService::roundNotFound);
		Stored stored = load(roundId);
		BlackjackRound round = BlackjackRound.restore(stored.round());
		CardStack shoe = new CardStack(stored.shoe());
		while (round.phase() != BlackjackRound.Phase.SETTLED) {
			if (round.phase() == BlackjackRound.Phase.INSURANCE) {
				round.insure(false);
			}
			else {
				round.stand(shoe);
			}
		}

		UUID requestId = UUID.randomUUID();
		long actionRequestId = requests.begin(userId, requestId, ACTION_TIMEOUT,
				RequestHash.of(ACTION_TIMEOUT, "round=" + roundId));
		blackjack.updateState(roundId, round.phase(), json(round, shoe));
		balance = settle(userId, actionRequestId, roundId, round, balance);
		requests.complete(actionRequestId, view(requestId, roundId, row.roundNo(), row.version() + 1, round, balance));
		return balance;
	}

	private long debit(long userId, long actionRequestId, long roundId, long sessionPlayerId, String target,
			long amount, long balance) {
		long betId = blackjack.insertBet(roundId, sessionPlayerId, target, amount);
		return ledger.debit(userId, balance, amount, actionRequestId, betId, ChipTransactionType.BET_DEBIT);
	}

	/**
	 * 손의 결과를 그 손의 본 베팅과 더블 추가금에 같이 적용하고, 보험은 따로 정산한다.
	 * 블랙잭은 DB에 WIN으로 저장하며 3:2는 지급액에 나타난다. 지급액 0은 거래를 만들지 않는다.
	 */
	private long settle(long userId, long actionRequestId, long roundId, BlackjackRound round, long balance) {
		Map<String, BlackjackRepository.Bet> bets = blackjack.bets(roundId);
		BlackjackSettlement settlement = round.settlement();
		Map<String, HandOutcome> outcomes = new LinkedHashMap<>();
		for (int i = 0; i < settlement.hands().size(); i++) {
			HandOutcome outcome = settlement.hands().get(i).outcome();
			outcomes.put("HAND_" + (i + 1), outcome);
			outcomes.put("DOUBLE_" + (i + 1), outcome);
		}
		List<ChipLedger.Move> payouts = new ArrayList<>();
		for (var entry : bets.entrySet()) {
			BlackjackRepository.Bet bet = entry.getValue();
			long payout;
			String outcome;
			if (entry.getKey().equals("INSURANCE")) {
				payout = settlement.insurancePayout();
				outcome = payout > 0 ? "WIN" : "LOSE";
			}
			else {
				HandOutcome handOutcome = outcomes.get(entry.getKey());
				payout = BlackjackRules.payout(handOutcome, bet.stake());
				outcome = handOutcome == HandOutcome.BLACKJACK ? "WIN" : handOutcome.name();
			}
			blackjack.settleBet(bet.id(), outcome, payout);
			payouts.add(ChipLedger.Move.credit(bet.id(), ChipTransactionType.SETTLEMENT, payout));
		}
		sessions.settleRound(roundId);
		// 손마다 SETTLEMENT 한 줄(지급 0은 건너뜀), 잔액 쓰기는 한 번.
		return ledger.apply(userId, balance, actionRequestId, payouts);
	}

	static RoundView view(UUID requestId, long roundId, int roundNo, long version, BlackjackRound round,
			long balance) {
		BlackjackSettlement settlement = round.settlement();
		List<PlayerHand> hands = round.hands();
		List<HandView> views = new ArrayList<>(hands.size());
		for (int i = 0; i < hands.size(); i++) {
			PlayerHand hand = hands.get(i);
			HandValue value = hand.value();
			HandResult result = settlement == null ? null : settlement.hands().get(i);
			views.add(new HandView(hand.cards(), hand.stake(), value.total(), value.soft(), hand.blackjack(),
					value.bust(), hand.doubled(), hand.done(), result == null ? null : result.outcome(),
					result == null ? null : result.payout()));
		}
		List<Card> dealer = round.visibleDealerCards();
		return new RoundView(requestId, roundId, roundNo, version, round.phase(), round.baseStake(),
				round.insuranceStake(), views, round.activeHand(), dealer, HandValue.of(dealer).total(),
				!round.holeRevealed(), round.allowedActions(), settlement == null ? null : settlement.totalStake(),
				settlement == null ? null : settlement.totalPayout(), balance);
	}

	private Stored load(long roundId) {
		String json = blackjack.state(roundId).orElseThrow(BlackjackService::roundNotFound);
		return mapper.readValue(json, Stored.class);
	}

	/** 끝난 판은 다시 카드를 받지 않으므로 남은 슈를 저장하지 않는다. */
	private String json(BlackjackRound round, CardStack shoe) {
		List<Card> remaining = round.phase() == BlackjackRound.Phase.SETTLED ? List.of() : shoe.remaining();
		return mapper.writeValueAsString(new Stored(round.state(), remaining));
	}

	private static ApiException roundNotFound() {
		return ApiException.notFound("ROUND_NOT_FOUND", "블랙잭 판을 찾을 수 없습니다.");
	}

	private static void validate(StartRequest request) {
		if (request.requestId() == null || request.stake() == null || request.expectedRoundNo() == null
				|| request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, stake, expectedRoundNo가 필요합니다.");
		}
		try {
			BlackjackRules.validateStake(request.stake());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_STAKE", "베팅 금액은 100칩 이상, 100칩 단위입니다.");
		}
	}

	private static void validate(ActionRequest request) {
		if (request.requestId() == null || request.action() == null || request.expectedVersion() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, action, expectedVersion이 필요합니다.");
		}
	}

	private static String rulesSnapshot(ObjectMapper mapper) {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("deckPolicy", Map.of("decks", BlackjackRules.DECKS, "reshuffle", "EVERY_ROUND"));
		rules.put("dealer", Map.of("hitsSoft17", true, "peek", true));
		rules.put("payoutIncludingStake", Map.of("BLACKJACK", "2.5", "WIN", "2", "PUSH", "1", "INSURANCE", "3"));
		rules.put("split", Map.of("maxHands", BlackjackRules.MAX_HANDS, "acesOneCard", true, "doubleAfterSplit", true));
		rules.put("insurance", "HALF_STAKE");
		rules.put("surrender", false);
		rules.put("minStake", BlackjackRules.MIN_STAKE);
		rules.put("maxStake", "BALANCE");
		rules.put("stakeUnit", BlackjackRules.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
