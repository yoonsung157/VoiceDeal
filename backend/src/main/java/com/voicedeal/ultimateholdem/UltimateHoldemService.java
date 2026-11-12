package com.voicedeal.ultimateholdem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.card.Card;
import com.voicedeal.chip.ChipLedger;
import com.voicedeal.chip.ChipService;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.poker.StandardHand;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.Action;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.BetResult;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.Phase;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.Showdown;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.Spot;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 얼티밋 홀덤 한 판: 카드 받기(앤티·블라인드·트립스 차감) → 프리플롭·플롭·리버 행동(플레이 차감 또는 체크·폴드) → 정산.
 * 비디오 포커처럼 요청마다 사용자 → 세션 → 라운드 순으로 잠그고, 판 버전이 클라이언트가 본 것과 같을 때만 바꾼다.
 * 딜러 카드와 아직 안 연 보드 카드는 서버 상태에만 있고 응답에는 정산 뒤에만 내보낸다.
 */
@Service
@Profile("!skeleton")
public class UltimateHoldemService {

	static final String ACTION_DEAL = "UTH_DEAL";
	static final String ACTION_PLAY = "UTH_ACTION";
	static final String ACTION_TIMEOUT = "UTH_TIMEOUT";
	/** 카드를 받은 뒤 이만큼 지나면 다음 상태 조회·새 판 시작·충전 때 폴드로 정산한다(기다려서 이득을 볼 수 없게). */
	static final int IDLE_HOURS = 3;
	static final String GAME_TYPE = "ULTIMATE_HOLDEM";
	static final int RULES_VERSION = 2;

	/** trips는 0이면 걸지 않는다. expectedRoundNo는 클라이언트가 알고 있는 마지막 판 번호(처음이면 0)다. */
	public record DealRequest(UUID requestId, Long ante, Long trips, Integer expectedRoundNo) {
	}

	public record ActionRequest(UUID requestId, Action action, Long expectedVersion) {
	}

	/**
	 * 응답에 내보내는 공개 정보. board는 지금까지 연 카드(프리플롭 0장, 플롭 3장, 리버·정산 5장),
	 * dealerCards·dealerHand·bets 등 결과는 정산 뒤에만 채운다. playerHand는 보드를 연 뒤의 지금 족보다.
	 */
	public record RoundView(UUID requestId, long roundId, int roundNo, long version, Phase phase, long ante, long trips,
			long play, boolean folded, List<Card> playerCards, List<Card> board, List<Card> dealerCards,
			StandardHand.Category playerHand, StandardHand.Category dealerHand, Boolean dealerQualifies, Integer winner,
			List<Action> allowedActions, List<BetResult> bets, long totalStake, Long totalPayout, long balanceAfter) {
	}

	public record StateResponse(long balance, int lastRoundNo, RoundView round) {
	}

	/** ultimate_holdem_rounds.state에 저장하는 서버 전용 상태. board는 처음부터 5장을 정해 둔다. */
	record Stored(Phase phase, long ante, long trips, long play, boolean folded, List<Card> playerHole,
			List<Card> dealerHole, List<Card> board) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final UltimateHoldemRepository holdem;
	private final ChipLedger ledger;
	private final UltimateHoldemDeckFactory decks;
	private final ObjectMapper mapper;
	/** game_rounds.rules_snapshot. 바뀌지 않으므로 서비스가 뜰 때 한 번 만든다. */
	private final String rulesSnapshot;

	public UltimateHoldemService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			UltimateHoldemRepository holdem, ChipLedger ledger, UltimateHoldemDeckFactory decks,
			ObjectMapper mapper) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.holdem = holdem;
		this.ledger = ledger;
		this.decks = decks;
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
		long current = balance;
		RoundView latest = sessions.latestRoundId(sessionId)
				.flatMap(sessions::findRound)
				.map(row -> view(null, row.id(), row.roundNo(), row.version(), load(row.id()), current))
				.orElse(null);
		return new StateResponse(balance, sessions.lastRoundNo(sessionId), latest);
	}

	@Transactional
	public RoundView deal(long userId, DealRequest request) {
		validate(request);
		long ante = request.ante();
		long trips = request.trips();
		String hash = RequestHash.of(ACTION_DEAL, "game=" + GAME_TYPE, "ante=" + ante, "trips=" + trips,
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
		// 앤티·블라인드·트립스에 더해 리버 1배 플레이까지는 낼 수 있어야 시작한다.
		if (balance < ante * 3 + trips) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다. 앤티의 3배와 트립스 금액이 필요합니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_DEAL, hash);
		int roundNo = lastRoundNo + 1;
		long roundId = sessions.createRound(seat.sessionId(), roundNo, rulesSnapshot);
		balance = debit(userId, actionRequestId, roundId, seat.sessionPlayerId(), Spot.ANTE, ante, balance);
		balance = debit(userId, actionRequestId, roundId, seat.sessionPlayerId(), Spot.BLIND, ante, balance);
		if (trips > 0) {
			balance = debit(userId, actionRequestId, roundId, seat.sessionPlayerId(), Spot.TRIPS, trips, balance);
		}

		List<Card> deck = decks.newDeck();
		Stored stored = new Stored(Phase.PREFLOP, ante, trips, 0, false, List.of(deck.get(0), deck.get(2)),
				List.of(deck.get(1), deck.get(3)), List.copyOf(deck.subList(4, 9)));
		holdem.insertState(roundId, Phase.PREFLOP.name(), mapper.writeValueAsString(stored));

		RoundView response = view(request.requestId(), roundId, roundNo, 0, stored, balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	@Transactional
	public RoundView act(long userId, long roundId, ActionRequest request) {
		if (request.requestId() == null || request.action() == null || request.expectedVersion() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, action, expectedVersion이 필요합니다.");
		}
		String hash = RequestHash.of(ACTION_PLAY, "round=" + roundId, "action=" + request.action(),
				"expectedVersion=" + request.expectedVersion());

		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_PLAY, hash, RoundView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}

		GameSessionRepository.Seat seat = sessions.findOpenSeat(userId, GAME_TYPE)
				.orElseThrow(UltimateHoldemService::roundNotFound);
		sessions.lockSession(seat.sessionId());
		GameSessionRepository.Round row = sessions.lockRound(roundId)
				.filter(found -> found.sessionId() == seat.sessionId())
				.orElseThrow(UltimateHoldemService::roundNotFound);
		if (!"IN_PROGRESS".equals(row.status())) {
			throw ApiException.conflict("ROUND_FINISHED", "이미 끝난 판입니다.");
		}
		if (row.version() != request.expectedVersion()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}
		Stored stored = load(roundId);
		Action action = request.action();
		if (!UltimateHoldemRules.allowed(stored.phase()).contains(action)) {
			throw ApiException.badRequest("INVALID_ACTION", "지금 단계에서 할 수 없는 행동입니다.");
		}
		long play = stored.ante() * action.multiple();
		if (balance < play) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족해 이 배수로 플레이할 수 없습니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_PLAY, hash);
		Stored next;
		if (action == Action.CHECK) {
			next = with(stored, stored.phase() == Phase.PREFLOP ? Phase.FLOP : Phase.RIVER, 0, false);
			holdem.updateState(roundId, next.phase().name(), mapper.writeValueAsString(next));
			sessions.bumpVersion(roundId);
		} else {
			if (play > 0) {
				balance = debit(userId, actionRequestId, roundId, seat.sessionPlayerId(), Spot.PLAY, play, balance);
			}
			next = settle(userId, actionRequestId, roundId, with(stored, Phase.SETTLED, play, action == Action.FOLD));
			balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		}

		RoundView response = view(request.requestId(), roundId, row.roundNo(), row.version() + 1, next, balance);
		requests.complete(actionRequestId, response);
		return response;
	}

	/** {@link #IDLE_HOURS}시간 넘게 방치된 판을 폴드로 정산한다(이미 낸 플레이가 없으므로 앤티·블라인드를 잃고 트립스는 받는다). */
	public long closeIdleRound(long userId, long balance) {
		var seat = sessions.findOpenSeat(userId, GAME_TYPE);
		if (seat.isEmpty()) {
			return balance;
		}
		sessions.lockSession(seat.get().sessionId());
		var idle = holdem.idleRoundId(seat.get().sessionId(), IDLE_HOURS);
		if (idle.isEmpty()) {
			return balance;
		}
		long roundId = idle.get();
		GameSessionRepository.Round row = sessions.lockRound(roundId).orElseThrow(UltimateHoldemService::roundNotFound);
		UUID requestId = UUID.randomUUID();
		long actionRequestId = requests.begin(userId, requestId, ACTION_TIMEOUT,
				RequestHash.of(ACTION_TIMEOUT, "round=" + roundId));
		Stored settled = settle(userId, actionRequestId, roundId, with(load(roundId), Phase.SETTLED, 0, true));
		long after = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		requests.complete(actionRequestId, view(requestId, roundId, row.roundNo(), row.version() + 1, settled, after));
		return after;
	}

	private long debit(long userId, long actionRequestId, long roundId, long sessionPlayerId, Spot spot, long stake,
			long balance) {
		long betId = holdem.insertBet(roundId, sessionPlayerId, spot, stake);
		return ledger.debit(userId, balance, stake, actionRequestId, betId, ChipTransactionType.BET_DEBIT);
	}

	/** 자리마다 정산하고 지급이 있으면 거래를 남긴다. 진 자리는 지급 0으로 정산만 한다. */
	private Stored settle(long userId, long actionRequestId, long roundId, Stored stored) {
		holdem.updateState(roundId, Phase.SETTLED.name(), mapper.writeValueAsString(stored));
		Showdown showdown = showdown(stored);
		List<ChipLedger.Move> payouts = new ArrayList<>();
		for (BetResult result : showdown.bets()) {
			long betId = holdem.betId(roundId, result.spot());
			holdem.settleBet(betId, result.outcome().name(), result.payout());
			payouts.add(ChipLedger.Move.credit(betId, ChipTransactionType.SETTLEMENT, result.payout()));
		}
		if (payouts.stream().anyMatch(move -> move.amount() > 0)) {
			// 자리마다 SETTLEMENT 한 줄(자리 순서대로 balance_after가 쌓임), 잔액 쓰기는 한 번.
			long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
			ledger.apply(userId, balance, actionRequestId, payouts);
		}
		sessions.settleRound(roundId);
		return stored;
	}

	private static Showdown showdown(Stored stored) {
		return UltimateHoldemRules.settle(stored.playerHole(), stored.dealerHole(), stored.board(), stored.ante(),
				stored.play(), stored.trips(), stored.folded());
	}

	private static Stored with(Stored s, Phase phase, long play, boolean folded) {
		return new Stored(phase, s.ante(), s.trips(), play, folded, s.playerHole(), s.dealerHole(), s.board());
	}

	static RoundView view(UUID requestId, long roundId, int roundNo, long version, Stored stored, long balance) {
		int shown = switch (stored.phase()) {
			case PREFLOP -> 0;
			case FLOP -> 3;
			case RIVER, SETTLED -> 5;
		};
		List<Card> board = List.copyOf(stored.board().subList(0, shown));
		StandardHand.Category playerHand = null;
		if (shown > 0) {
			List<Card> cards = new ArrayList<>(stored.playerHole());
			cards.addAll(board);
			playerHand = StandardHand.best(cards).category();
		}
		long staked = stored.ante() * 2 + stored.trips() + stored.play();
		if (stored.phase() != Phase.SETTLED) {
			List<Action> allowed = UltimateHoldemRules.allowed(stored.phase()).stream()
					.filter(action -> balance >= stored.ante() * action.multiple())
					.toList();
			return new RoundView(requestId, roundId, roundNo, version, stored.phase(), stored.ante(), stored.trips(), 0,
					false, stored.playerHole(), board, List.of(), playerHand, null, null, null, allowed, null, staked, null,
					balance);
		}
		Showdown showdown = showdown(stored);
		return new RoundView(requestId, roundId, roundNo, version, Phase.SETTLED, stored.ante(), stored.trips(),
				stored.play(), stored.folded(), stored.playerHole(), board, stored.dealerHole(), playerHand,
				showdown.dealer().category(), showdown.dealerQualifies(), showdown.winner(), List.of(), showdown.bets(),
				showdown.totalStake(), showdown.totalPayout(), balance);
	}

	private Stored load(long roundId) {
		String json = holdem.state(roundId).orElseThrow(UltimateHoldemService::roundNotFound);
		return mapper.readValue(json, Stored.class);
	}

	private static ApiException roundNotFound() {
		return ApiException.notFound("ROUND_NOT_FOUND", "얼티밋 홀덤 판을 찾을 수 없습니다.");
	}

	private static void validate(DealRequest request) {
		if (request.requestId() == null || request.ante() == null || request.trips() == null
				|| request.expectedRoundNo() == null || request.expectedRoundNo() < 0) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, ante, trips, expectedRoundNo가 필요합니다.");
		}
		try {
			UltimateHoldemRules.validateStakes(request.ante(), request.trips());
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("INVALID_STAKE", "앤티는 100칩 이상, 트립스는 0 또는 100칩 이상, 100칩 단위입니다.");
		}
	}

	private static String rulesSnapshot(ObjectMapper mapper) {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("deckPolicy", Map.of("decks", 1, "reshuffle", "EVERY_ROUND"));
		rules.put("play", Map.of("PREFLOP", List.of(4, 3), "FLOP", List.of(2), "RIVER", List.of(1)));
		rules.put("dealerQualifies", "ONE_PAIR");
		rules.put("blindPayoutExcludingStake", Map.of("ROYAL_FLUSH", "500:1", "STRAIGHT_FLUSH", "50:1",
				"FOUR_OF_A_KIND", "10:1", "FULL_HOUSE", "3:1", "FLUSH", "3:2", "STRAIGHT", "1:1"));
		rules.put("tripsPayoutExcludingStake", Map.of("ROYAL_FLUSH", 50, "STRAIGHT_FLUSH", 40, "FOUR_OF_A_KIND", 30,
				"FULL_HOUSE", 8, "FLUSH", 7, "STRAIGHT", 4, "THREE_OF_A_KIND", 3));
		rules.put("minAnte", UltimateHoldemRules.MIN_ANTE);
		rules.put("maxAnte", "BALANCE");
		rules.put("maxTrips", "BALANCE");
		rules.put("stakeUnit", UltimateHoldemRules.STAKE_UNIT);
		return mapper.writeValueAsString(rules);
	}
}
