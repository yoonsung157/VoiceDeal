package com.voicedeal.holdem;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardStack;
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.poker.PokerRoomService;
import com.voicedeal.poker.PokerTableRepository.Room;
import com.voicedeal.poker.PokerTableRepository.SeatRow;
import com.voicedeal.poker.StandardHand;
import com.voicedeal.sevenpoker.SevenPokerNotifier;
import com.voicedeal.sevenpoker.SevenPokerRules;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 텍사스 홀덤 방과 판. 방·잠금·판 열기·정산 기록은 세븐 포커와 같아 {@link PokerRoomService}를 쓰고(블라인드도 판을 열 때
 * POT_DEBIT으로 낸다), 여기에는 버튼 넘기기, 노리밋 베팅 요청, 팟 나눠 받기 기록, 화면 정보만 있다. 판 엔진은 {@link HoldemRound}다.
 * 시간 초과와 다음 판 자동 시작은 {@link HoldemScheduler}가 1초마다 부른다.
 */
@Service
@Profile("!skeleton")
public class HoldemService extends PokerRoomService<HoldemRound, HoldemRound.State, HoldemService.RoomView> {

	static final String GAME_TYPE = "HOLDEM";
	static final String ACTION_PLAY = "HOLDEM_ACTION";
	/** 판이 끝나고 다음 판을 자동으로 시작하기까지의 시간(쇼다운 카드를 볼 시간 포함). */
	static final int NEXT_HAND_SECONDS = 6;
	static final int RULES_VERSION = 1;

	/** amount는 RAISE일 때 이번 베팅 라운드에 놓을 총액(raise to)이다. expectedVersion은 클라이언트가 마지막으로 받은 판 버전이다. */
	public record ActionRequest(UUID requestId, HoldemAction action, Long amount, Long expectedVersion) {
	}

	/**
	 * 판에 참여한 사람. holeCards는 보는 사람에게 보이는 카드만 담는다(본인, 쇼다운의 남은 사람).
	 * handName은 홀 카드가 보이고 보드가 3장 이상일 때의 족보다. payout은 정산 뒤에만 채운다.
	 */
	public record PlayerView(int seatNo, long userId, long stack, long streetBet, long contributed, boolean folded,
			boolean allIn, List<Card> holeCards, String handName, Long payout) {
	}

	public record PotView(long amount, long fee, List<Integer> winnerSeatNos, List<Long> shares) {
	}

	/**
	 * myActions는 보는 사람이 지금 할 수 있는 행동과 실제로 낼 칩(레이즈는 가장 작은 레이즈 금액)이다(차례가 아니면 비어 있음).
	 * minRaiseTo·maxRaiseTo는 레이즈할 수 있을 때 이번 라운드 총액의 범위다.
	 */
	public record HandView(long roundId, int roundNo, long version, HoldemRound.Phase phase, int street,
			int buttonSeatNo, int smallBlindSeatNo, int bigBlindSeatNo, Integer actorSeatNo, Instant deadlineAt,
			long pot, long currentBet, List<Card> board, List<PlayerView> players, Map<HoldemAction, Long> myActions,
			Long minRaiseTo, Long maxRaiseTo, boolean showdown, List<PotView> pots) {
	}

	/** hand는 가장 최근 판(진행 중이거나 막 끝난 판). 없으면 null. mySeatNo는 앉아 있지 않으면 null. */
	public record RoomView(UUID requestId, long roomId, String name, long hostUserId, Integer mySeatNo,
			List<SeatView> seats, Instant nextHandAt, HandView hand, long balance) {
	}

	private final HoldemRepository holdem;
	private final HoldemDeckFactory decks;
	private final String rulesSnapshot;

	public HoldemService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			HoldemRepository holdem, ChipTransactionRepository transactions, HoldemDeckFactory decks, ObjectMapper mapper,
			SevenPokerNotifier notifier) {
		super(users, requests, sessions, holdem, transactions, mapper, notifier,
				new Game(GAME_TYPE, "홀덤", HoldemRules.MIN_SEATS, HoldemRules.MAX_SEATS, HoldemRules.MIN_BUY_IN,
						"2,000칩 이상 있어야 앉을 수 있습니다.", NEXT_HAND_SECONDS, HoldemRules.BET_SECONDS,
						HoldemRules.BET_SECONDS, SevenPokerRules.IDLE_ROOM_MINUTES, "HOLDEM_BLIND"),
				RoomView.class, HoldemRound.State.class);
		this.holdem = holdem;
		this.decks = decks;
		this.rulesSnapshot = buildRulesSnapshot();
	}

	// --- 판 ---

	@Transactional
	public RoomView act(long userId, long roundId, ActionRequest request) {
		requireRequestId(request.requestId());
		if (request.action() == null || request.expectedVersion() == null
				|| (request.action() == HoldemAction.RAISE && request.amount() == null)) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, action, expectedVersion(레이즈는 amount)이 필요합니다.");
		}
		HoldemAction action = request.action();
		long raiseTo = action == HoldemAction.RAISE ? request.amount() : 0;
		String hash = RequestHash.of(ACTION_PLAY, "round=" + roundId, "action=" + action, "amount=" + raiseTo,
				"expectedVersion=" + request.expectedVersion());
		Room room = lockRoomOf(roundId);
		GameSessionRepository.Round row = lockRound(roundId);
		long balance = lockUser(userId);
		var replayed = replay(userId, request.requestId(), ACTION_PLAY, hash);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Hand<HoldemRound> hand = requireInProgress(row);
		if (row.version() != request.expectedVersion()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}
		int seat = requireSeat(hand, userId);
		if (!hand.round.allowedActions(seat).contains(action)) {
			throw ApiException.conflict("ACTION_NOT_ALLOWED", "지금은 할 수 없는 행동입니다.");
		}
		if (action == HoldemAction.RAISE && !hand.round.validRaise(seat, raiseTo)) {
			throw ApiException.badRequest("INVALID_RAISE", "레이즈는 " + hand.round.minRaiseTo() + "칩 이상, 남은 칩 미만, 50칩 단위입니다. 전부 걸려면 올인을 눌러 주세요.");
		}
		long put = action == HoldemAction.RAISE ? hand.round.raiseCost(seat, raiseTo) : hand.round.amountFor(seat, action);
		if (balance < put) {
			throw new IllegalStateException("balance " + balance + " below engine stack for user " + userId);
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_PLAY, hash);
		if (put > 0) {
			long betId = holdem.bets(roundId).get(hand.players.get(seat).sessionPlayerId()).id();
			debit(userId, actionRequestId, betId, put, balance);
		}
		hand.timedOut.remove(seat);
		hand.round.act(seat, action, raiseTo, hand.deck);
		afterChange(room, hand, HoldemRules.BET_SECONDS);
		notifier.handChanged(room.id());
		RoomView response = view(request.requestId(), room, userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	// --- 엔진 ---

	/** 칩이 있으면(블라인드보다 적어도 올인으로) 판에 낀다. */
	@Override
	protected boolean canPlay(long balance) {
		return balance > 0;
	}

	/** 버튼은 지난 버튼 다음 좌석 번호의 사람(처음이면 첫 사람)에게 간다. 버튼은 판을 열 때만 바뀌므로 잠근 방의 값이 최신이다. */
	@Override
	protected HoldemRound deal(Room room, List<SeatRow> seats, List<Long> stacks, CardStack deck) {
		Integer previous = room.buttonSeatNo();
		int button = 0;
		if (previous != null) {
			for (int i = 0; i < seats.size(); i++) {
				if (seats.get(i).seatNo() > previous) {
					button = i;
					break;
				}
				if (i == seats.size() - 1) {
					button = 0;
				}
			}
		}
		holdem.setButton(room.id(), seats.get(button).seatNo());
		return HoldemRound.deal(stacks, button, deck);
	}

	@Override
	protected void timeout(Hand<HoldemRound> hand) {
		hand.timedOut.add(hand.round.actor());
		hand.round.timeout(hand.deck);
	}

	@Override
	protected void foldLeaving(Hand<HoldemRound> hand, Set<Long> leaving) {
		HoldemRound round = hand.round;
		while (round.phase() == HoldemRound.Phase.BETTING
				&& leaving.contains(hand.players.get(round.actor()).sessionPlayerId())) {
			round.act(round.actor(), HoldemAction.FOLD, 0, hand.deck);
		}
	}

	@Override
	protected HoldemRound restore(HoldemRound.State state) {
		return HoldemRound.restore(state);
	}

	@Override
	protected HoldemRound.State state(HoldemRound round) {
		return round.state();
	}

	@Override
	protected List<Card> newDeck() {
		return decks.newDeck();
	}

	// --- 정산 ---

	@Override
	protected List<Long> returned(HoldemRound round) {
		return round.settlement().returned();
	}

	@Override
	protected List<Long> payouts(HoldemRound round) {
		return round.settlement().payouts();
	}

	@Override
	protected Set<Integer> winners(HoldemRound round) {
		Set<Integer> winners = new TreeSet<>();
		for (HoldemPots.Pot pot : round.settlement().pots()) {
			winners.addAll(pot.winners());
		}
		return winners;
	}

	@Override
	protected void recordPots(Hand<HoldemRound> hand) {
		long roundId = hand.row.id();
		List<HoldemPots.Pot> pots = hand.round.settlement().pots();
		for (int i = 0; i < pots.size(); i++) {
			HoldemPots.Pot pot = pots.get(i);
			holdem.insertPot(roundId, i + 1, pot.amount(), pot.fee());
			for (int w = 0; w < pot.winners().size(); w++) {
				holdem.insertPotWinner(roundId, i + 1, hand.players.get(pot.winners().get(w)).sessionPlayerId(),
						pot.shares().get(w));
			}
		}
	}

	// --- 화면 정보 ---

	@Override
	protected RoomView roomView(UUID requestId, Room current, Integer mySeatNo, List<SeatView> seats,
			Hand<HoldemRound> latest, long viewerId, long balance) {
		return new RoomView(requestId, current.id(), current.name(), current.hostUserId(), mySeatNo, seats,
				current.nextHandAt(), latest == null ? null : handView(latest, viewerId), balance);
	}

	private HandView handView(Hand<HoldemRound> hand, long viewerId) {
		HoldemRound round = hand.round;
		HoldemPots settlement = round.settlement();
		int me = hand.seatOf(viewerId);
		List<PlayerView> players = new ArrayList<>();
		for (int seat = 0; seat < hand.players.size(); seat++) {
			Player player = hand.players.get(seat);
			List<Card> hole = round.holeCardsFor(me, seat);
			StandardHand.Category category = hole.isEmpty() || round.folded(seat) && seat != me ? null : round.handOf(seat);
			players.add(new PlayerView(player.seatNo(), player.userId(), round.stack(seat), round.streetBet(seat),
					round.contributed(seat), round.folded(seat), !round.folded(seat) && round.stack(seat) == 0, hole,
					category == null ? null : category.label(), settlement == null ? null : settlement.payouts().get(seat)));
		}
		Map<HoldemAction, Long> myActions = new LinkedHashMap<>();
		Long minRaiseTo = null;
		Long maxRaiseTo = null;
		if (me >= 0) {
			for (HoldemAction action : round.allowedActions(me)) {
				myActions.put(action, round.amountFor(me, action));
			}
			if (myActions.containsKey(HoldemAction.RAISE)) {
				minRaiseTo = round.minRaiseTo();
				maxRaiseTo = round.maxRaiseTo(me);
			}
		}
		List<PotView> pots = settlement == null ? List.of()
				: settlement.pots().stream()
						.map(pot -> new PotView(pot.amount(), pot.fee(),
								pot.winners().stream().map(w -> hand.players.get(w).seatNo()).toList(), pot.shares()))
						.toList();
		Integer actorSeatNo = round.actor() >= 0 ? hand.players.get(round.actor()).seatNo() : null;
		GameSessionRepository.Round row = hand.row;
		return new HandView(row.id(), row.roundNo(), row.version(), round.phase(), round.street(),
				hand.players.get(round.button()).seatNo(), hand.players.get(round.smallBlind()).seatNo(),
				hand.players.get(round.bigBlind()).seatNo(), actorSeatNo, hand.deadline,
				round.pot(), round.currentBet(), round.board(), players, myActions, minRaiseTo, maxRaiseTo,
				round.showdown(), pots);
	}

	// --- 규칙 ---

	@Override
	protected String rulesSnapshot() {
		return rulesSnapshot;
	}

	/** 판마다 같은 내용이라 서비스가 뜰 때 한 번만 만든다. */
	private String buildRulesSnapshot() {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("decks", HoldemRules.DECKS);
		rules.put("seats", Map.of("min", HoldemRules.MIN_SEATS, "max", HoldemRules.MAX_SEATS));
		rules.put("blinds", Map.of("small", HoldemRules.SMALL_BLIND, "big", HoldemRules.BIG_BLIND));
		rules.put("betting", "NO_LIMIT");
		rules.put("unit", HoldemRules.UNIT);
		rules.put("feePercent", HoldemRules.FEE_PERCENT);
		rules.put("minBuyIn", HoldemRules.MIN_BUY_IN);
		rules.put("betSeconds", HoldemRules.BET_SECONDS);
		rules.put("hands", "STANDARD");
		return mapper.writeValueAsString(rules);
	}
}
