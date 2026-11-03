package com.voicedeal.videopoker;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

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
 * 비디오 포커 한 판을 두 요청(카드 받기 → 남길 카드를 고르고 바꾸기)으로 진행한다.
 * 블랙잭처럼 요청마다 사용자 → 세션 → 라운드 순으로 잠그고, 판 버전이 클라이언트가 본 것과 같을 때만 바꾼다.
 * 판돈은 카드 받기 때 차감하고, 바꾸기 뒤 족보로 정산한다.
 */
@Service
@Profile("!skeleton")
public class VideoPokerService {

	static final String ACTION_DEAL = "VIDEO_POKER_DEAL";
	static final String ACTION_DRAW = "VIDEO_POKER_DRAW";
	static final String ACTION_TIMEOUT = "VIDEO_POKER_TIMEOUT";
	/** 카드를 받은 뒤 이만큼 지나면 다음 상태 조회·새 판 시작·충전 때 5장을 모두 남긴 채 정산한다. */
	static final int IDLE_HOURS = 3;
	static final String GAME_TYPE = "VIDEO_POKER";
	static final int RULES_VERSION = 1;

	public enum Phase {
		DEALT, SETTLED
	}

	/** expectedRoundNo는 클라이언트가 알고 있는 마지막 판 번호(처음이면 0)다. */
	public record DealRequest(UUID requestId, Long stake, Integer expectedRoundNo) {
	}

	/** held는 남길 카드의 자리(0~4)다. 비어 있으면 5장을 모두 바꾼다. */
	public record DrawRequest(UUID requestId, List<Integer> held, Long expectedVersion) {
	}

	/**
	 * 응답에 내보내는 공개 정보. 남은 덱은 넣지 않는다.
	 * hand는 지금 5장의 족보(받은 직후에도 알려 준다)이고, held·outcome·payout은 정산 뒤에만 채운다.
	 */
	public record RoundView(UUID requestId, long roundId, int roundNo, long version, Phase phase, long stake,
			List<Card> cards, VideoPokerHand hand, int multiplier, List<Integer> held, String outcome, Long payout,
			long balanceAfter) {
	}

	/** round는 이 사용자의 가장 최근 판(진행 중이면 이어서 할 판). 없으면 null. */
	public record StateResponse(long balance, int lastRoundNo, RoundView round) {
	}

	/** video_poker_rounds.state에 저장하는 서버 전용 상태. 끝난 판은 deck이 비어 있다. */
	record Stored(Phase phase, long stake, List<Card> cards, List<Integer> held, List<Card> deck) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final VideoPokerRepository videoPoker;
	private final ChipTransactionRepository transactions;
	private final VideoPokerDeckFactory decks;
	private final ObjectMapper mapper;

	public VideoPokerService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			VideoPokerRepository videoPoker, ChipTransactionRepository transactions, VideoPokerDeckFactory decks,
			ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.videoPoker = videoPoker;
		this.transactions = transactions;
		this.decks = decks;
		this.mapper = mapper;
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
				.map(row -> view(null, row.id(), row.roundNo(), row.version(), load(row.id()), balance))
				.orElse(null);
		return new StateResponse(balance, sessions.lastRoundNo(sessionId), latest);
	}

	@Transactional
	public RoundView deal(long userId, DealRequest request) {
		validate(request);
		long stake = request.stake();
		String hash = RequestHash.of(ACTION_DEAL, "game=" + GAME_TYPE, "stake=" + stake,
				"expectedRoundNo=" + request.expectedRoundNo());

		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_DEAL, hash, RoundView.class);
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

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_DEAL, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot());
		long betId = videoPoker.insertBet(roundId, seat.sessionPlayerId(), stake);
		balance -= stake;
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -stake, balance);

		List<Card> deck = decks.newDeck();
		Stored stored = new Stored(Phase.DEALT, stake, List.copyOf(deck.subList(0, VideoPokerRules.HAND_SIZE)), null,
				List.copyOf(deck.subList(VideoPokerRules.HAND_SIZE, deck.size())));
		videoPoker.insertState(roundId, Phase.DEALT.name(), mapper.writeValueAsString(stored));

		RoundView response = view(request.requestId(), roundId, roundNo, 0, stored, balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	@Transactional
	public RoundView draw(long userId, long roundId, DrawRequest request) {
		List<Integer> held = validate(request);
		String hash = RequestHash.of(ACTION_DRAW, "round=" + roundId, "held=" + held,
				"expectedVersion=" + request.expectedVersion());

		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_DRAW, hash, RoundView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}

		GameSessionRepository.Seat seat = sessions.findOpenSeat(userId, GAME_TYPE)
				.orElseThrow(VideoPokerService::roundNotFound);
		sessions.lockSession(seat.sessionId());
		GameSessionRepository.Round row = sessions.lockRound(roundId)
				.filter(found -> found.sessionId() == seat.sessionId())
				.orElseThrow(VideoPokerService::roundNotFound);
		if (!"IN_PROGRESS".equals(row.status())) {
			throw ApiException.conflict("ROUND_FINISHED", "이미 끝난 판입니다.");
		}
		if (row.version() != request.expectedVersion()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_DRAW, hash);
		Stored settled = drawAndSettle(userId, actionRequestId, roundId, load(roundId), held);
		balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);

		RoundView response = view(request.requestId(), roundId, row.roundNo(), row.version() + 1, settled, balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	/**
	 * 카드를 받은 뒤 {@link #IDLE_HOURS}시간이 지난 판을 5장 모두 남긴 채 정산한다.
	 * 받은 패 그대로 끝내므로 기다려서 이득을 볼 수 없다. 사용자 행을 잠근 상태에서 호출하며, 정산 뒤 잔액을 돌려준다.
	 */
	public long closeIdleRound(long userId, long balance) {
		var seat = sessions.findOpenSeat(userId, GAME_TYPE);
		if (seat.isEmpty()) {
			return balance;
		}
		sessions.lockSession(seat.get().sessionId());
		var idle = videoPoker.idleRoundId(seat.get().sessionId(), IDLE_HOURS);
		if (idle.isEmpty()) {
			return balance;
		}
		long roundId = idle.get();
		GameSessionRepository.Round row = sessions.lockRound(roundId).orElseThrow(VideoPokerService::roundNotFound);
		UUID requestId = UUID.randomUUID();
		long actionRequestId = requests.begin(userId, requestId, ACTION_TIMEOUT,
				RequestHash.of(ACTION_TIMEOUT, "round=" + roundId));
		Stored settled = drawAndSettle(userId, actionRequestId, roundId, load(roundId), List.of(0, 1, 2, 3, 4));
		long after = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		requests.complete(actionRequestId, view(requestId, roundId, row.roundNo(), row.version() + 1, settled, after));
		return after;
	}

	/** 남기지 않은 자리를 덱 앞에서부터 바꾸고, 족보대로 베팅을 정산한다. 배수 1은 PUSH, 2 이상은 WIN이다. */
	private Stored drawAndSettle(long userId, long actionRequestId, long roundId, Stored stored, List<Integer> held) {
		List<Card> cards = new ArrayList<>(stored.cards());
		int next = 0;
		for (int i = 0; i < cards.size(); i++) {
			if (!held.contains(i)) {
				cards.set(i, stored.deck().get(next++));
			}
		}
		Stored settled = new Stored(Phase.SETTLED, stored.stake(), List.copyOf(cards), held, List.of());
		videoPoker.updateState(roundId, Phase.SETTLED.name(), mapper.writeValueAsString(settled));

		VideoPokerHand hand = VideoPokerRules.evaluate(cards);
		long payout = VideoPokerRules.payout(hand, stored.stake());
		VideoPokerRepository.Bet bet = videoPoker.bet(roundId);
		videoPoker.settleBet(bet.id(), outcome(hand), payout);
		if (payout > 0) {
			long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound) + payout;
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, bet.id(), ChipTransactionType.SETTLEMENT, payout, balance);
		}
		sessions.settleRound(roundId);
		return settled;
	}

	static String outcome(VideoPokerHand hand) {
		return hand.multiplier() > 1 ? "WIN" : hand.multiplier() == 1 ? "PUSH" : "LOSE";
	}

	static RoundView view(UUID requestId, long roundId, int roundNo, long version, Stored stored, long balance) {
		VideoPokerHand hand = VideoPokerRules.evaluate(stored.cards());
		boolean settled = stored.phase() == Phase.SETTLED;
		return new RoundView(requestId, roundId, roundNo, version, stored.phase(), stored.stake(), stored.cards(), hand,
				hand.multiplier(), settled ? stored.held() : null, settled ? outcome(hand) : null,
				settled ? VideoPokerRules.payout(hand, stored.stake()) : null, balance);
	}

	private Stored load(long roundId) {
		String json = videoPoker.state(roundId).orElseThrow(VideoPokerService::roundNotFound);
		return mapper.readValue(json, Stored.class);
	}

	private static ApiException roundNotFound() {
		return ApiException.notFound("ROUND_NOT_FOUND", "비디오 포커 판을 찾을 수 없습니다.");
	}

	private static void validate(DealRequest request) {
		if (request.requestId() == null || request.stake() == null || request.expectedRoundNo() == null
				|| request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, stake, expectedRoundNo가 필요합니다.");
		}
		try {
			VideoPokerRules.validateStake(request.stake());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_STAKE", "베팅 금액은 100~10,000칩, 100칩 단위입니다.");
		}
	}

	/** 남길 자리를 정렬해 돌려준다. 순서만 다른 재전송도 같은 요청으로 본다. */
	private static List<Integer> validate(DrawRequest request) {
		if (request.requestId() == null || request.held() == null || request.expectedVersion() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, held, expectedVersion이 필요합니다.");
		}
		TreeSet<Integer> held = new TreeSet<>();
		for (Integer index : request.held()) {
			if (index == null || index < 0 || index >= VideoPokerRules.HAND_SIZE || !held.add(index)) {
				throw ApiException.badRequest("INVALID_HELD", "남길 카드는 0~4번 자리를 한 번씩만 고를 수 있습니다.");
			}
		}
		return List.copyOf(held);
	}

	private String rulesSnapshot() {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("variant", "JACKS_OR_BETTER_8_5");
		rules.put("deckPolicy", Map.of("decks", 1, "reshuffle", "EVERY_ROUND"));
		Map<String, Integer> paytable = new LinkedHashMap<>();
		for (VideoPokerHand hand : VideoPokerHand.values()) {
			paytable.put(hand.name(), hand.multiplier());
		}
		rules.put("payoutIncludingStake", paytable);
		rules.put("doubleUp", false);
		rules.put("minStake", VideoPokerRules.MIN_STAKE);
		rules.put("maxStake", VideoPokerRules.MAX_STAKE);
		rules.put("stakeUnit", VideoPokerRules.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
