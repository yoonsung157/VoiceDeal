package com.voicedeal.hilo;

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
import com.voicedeal.poker.PokerTableRepository.Room;
import com.voicedeal.sevenpoker.PokerHand;
import com.voicedeal.sevenpoker.SevenPokerAction;
import com.voicedeal.sevenpoker.SevenPokerNotifier;
import com.voicedeal.sevenpoker.SevenPokerRules;
import com.voicedeal.sevenpoker.StudPokerService;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 하이로우 방과 판. 방·초이스·베팅·정산 기록은 세븐 포커와 같아 {@link StudPokerService}를 쓰고,
 * 여기에는 히든 베팅 뒤 선언(하이·로우·스윙) 단계와 하이·로우 정산, 화면 정보만 있다.
 * 시간 초과와 다음 판 자동 시작은 {@link HiLoScheduler}가 1초마다 부른다.
 */
@Service
@Profile("!skeleton")
public class HiLoService extends StudPokerService<HiLoRound, HiLoRound.State, HiLoService.RoomView> {

	static final String GAME_TYPE = "HILO";
	static final String ACTION_DECLARE = "HILO_DECLARE";
	/** 선언 제한 시간(모두 동시에). */
	static final int DECLARE_SECONDS = 15;
	/** 판이 끝나고 다음 판을 자동으로 시작하기까지의 시간. */
	static final int NEXT_HAND_SECONDS = 5;
	static final int RULES_VERSION = 1;

	/** 히든 베팅 뒤 하이·로우·스윙 선언. */
	public record DeclareRequest(UUID requestId, Declaration declaration) {
	}

	/**
	 * 판에 참여한 사람. downCards는 보는 사람에게 보이는 숨은 카드만 담는다(본인, 끝까지 간 판의 남은 사람).
	 * handName·lowName은 모든 카드가 보일 때의 하이 족보·로우 이름(로우가 없으면 null), openHandName은 공개 카드만의 족보다.
	 * declared는 선언했는지(선언 중에도 모두에게 보임), declaration은 본인 것이거나 정산 뒤에만 채운다. payout은 정산 뒤에만 채운다.
	 */
	public record PlayerView(int seatNo, long userId, long stack, long streetBet, long contributed, boolean folded,
			List<Card> upCards, int downCount, List<Card> downCards, boolean chosen, String handName, String lowName,
			String openHandName, boolean declared, Declaration declaration, Long payout) {
	}

	/** 팟 하나를 받은 몫. side는 HIGH·LOW·ALL이다. */
	public record ShareView(int seatNo, String side, long amount) {
	}

	public record PotView(long amount, long fee, List<ShareView> shares) {
	}

	/** myActions는 보는 사람이 지금 할 수 있는 행동과 실제로 낼 칩이다(차례가 아니면 비어 있음). */
	public record HandView(long roundId, int roundNo, long version, HiLoRound.Phase phase, int street,
			Integer actorSeatNo, Instant deadlineAt, long pot, long currentBet, int raises, List<PlayerView> players,
			Map<SevenPokerAction, Long> myActions, boolean showdown, List<PotView> pots) {
	}

	/** hand는 가장 최근 판(진행 중이거나 막 끝난 판). 없으면 null. mySeatNo는 앉아 있지 않으면 null. */
	public record RoomView(UUID requestId, long roomId, String name, long hostUserId, Integer mySeatNo,
			List<SeatView> seats, Instant nextHandAt, HandView hand, long balance) {
	}

	private final HiLoRepository hilo;
	private final HiLoDeckFactory decks;
	private final String rulesSnapshot;

	public HiLoService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			HiLoRepository poker, ChipTransactionRepository transactions, HiLoDeckFactory decks,
			ObjectMapper mapper, SevenPokerNotifier notifier) {
		super(users, requests, sessions, poker, transactions, mapper, notifier,
				new Game(GAME_TYPE, "하이로우", SevenPokerRules.MIN_SEATS, SevenPokerRules.MAX_SEATS,
						SevenPokerRules.MIN_BUY_IN, "1,000칩 이상 있어야 앉을 수 있습니다.", NEXT_HAND_SECONDS,
						SevenPokerRules.BET_SECONDS, SevenPokerRules.CHOICE_SECONDS, SevenPokerRules.IDLE_ROOM_MINUTES,
						"HILO_ANTE"),
				RoomView.class, HiLoRound.State.class);
		this.hilo = poker;
		this.decks = decks;
		this.rulesSnapshot = buildRulesSnapshot();
	}

	// --- 선언 ---

	/** 히든 베팅 뒤 선언. 모두 동시에 고르고, 모두 고르면 바로 정산한다. 로우·스윙은 로우가 있어야 고를 수 있다. */
	@Transactional
	public RoomView declare(long userId, long roundId, DeclareRequest request) {
		requireRequestId(request.requestId());
		if (request.declaration() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId와 declaration이 필요합니다.");
		}
		Declaration declaration = request.declaration();
		String hash = RequestHash.of(ACTION_DECLARE, "round=" + roundId, "declaration=" + declaration);
		Room room = lockRoomOf(roundId);
		GameSessionRepository.Round row = lockRound(roundId);
		lockUser(userId);
		var replayed = replay(userId, request.requestId(), ACTION_DECLARE, hash);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Hand<HiLoRound> hand = requireInProgress(row);
		int seat = requireSeat(hand, userId);
		if (hand.round.phase() != HiLoRound.Phase.DECLARE || hand.round.folded(seat)) {
			throw ApiException.conflict("DECLARE_CLOSED", "지금은 선언할 수 없습니다.");
		}
		if (hand.round.hasDeclared(seat)) {
			throw ApiException.conflict("ALREADY_DECLARED", "이미 선언했습니다.");
		}
		if (declaration != Declaration.HIGH && hand.round.lowOf(seat) == null) {
			throw ApiException.conflict("NO_LOW_HAND", "숫자가 다른 카드 5장이 없어 로우·스윙을 선언할 수 없습니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_DECLARE, hash);
		hand.timedOut.remove(seat);
		hand.round.declare(seat, declaration);
		afterChange(room, hand, null);
		notifier.handChanged(room.id());
		RoomView response = view(request.requestId(), room, userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	/**
	 * 선언 단계에 나가면 바로 하이로 선언해 둔다. 예전에는 다른 사람이 선언하거나 시간이 끝날 때까지
	 * 모두가 기다렸다(2026-11-11 점검 ㉑). 마지막 선언이면 판이 바로 정산된다.
	 */
	@Override
	protected void onLeaveDuringHand(Room room, Hand<HiLoRound> hand, int seat) {
		if (!hand.round.folded(seat) && hand.round.phase() == HiLoRound.Phase.DECLARE && !hand.round.hasDeclared(seat)) {
			afterChange(room, hand, null);
			return;
		}
		super.onLeaveDuringHand(room, hand, seat);
	}

	/** 선언 중이면 아직 고르지 않은 사람 모두가 시간 초과이고 하이로 본다. */
	@Override
	protected void timeout(Hand<HiLoRound> hand) {
		if (hand.round.phase() != HiLoRound.Phase.DECLARE) {
			super.timeout(hand);
			return;
		}
		for (int seat = 0; seat < hand.players.size(); seat++) {
			if (!hand.round.folded(seat) && !hand.round.hasDeclared(seat)) {
				hand.timedOut.add(seat);
			}
		}
		hand.round.timeoutDeclare();
	}

	/** 나가기를 예약한 사람이 선언할 차례면 하이로 본다. */
	@Override
	protected void foldLeaving(Hand<HiLoRound> hand, Set<Long> leaving) {
		super.foldLeaving(hand, leaving);
		HiLoRound round = hand.round;
		if (round.phase() == HiLoRound.Phase.DECLARE) {
			for (int seat = 0; seat < hand.players.size() && round.phase() == HiLoRound.Phase.DECLARE; seat++) {
				if (!round.folded(seat) && !round.hasDeclared(seat)
						&& leaving.contains(hand.players.get(seat).sessionPlayerId())) {
					round.declare(seat, Declaration.HIGH);
				}
			}
		}
	}

	/** 베팅에서 선언으로 넘어가면(마감을 새로 잡는 요청에서만) 선언 제한 시간을 둔다. */
	@Override
	protected Integer resetSeconds(HiLoRound round, Integer resetSeconds) {
		return round.phase() == HiLoRound.Phase.DECLARE && resetSeconds != null ? Integer.valueOf(DECLARE_SECONDS) : resetSeconds;
	}

	// --- 엔진 ---

	@Override
	protected HiLoRound dealRound(List<Long> stacks, CardStack deck) {
		return HiLoRound.deal(stacks, deck);
	}

	@Override
	protected HiLoRound restore(HiLoRound.State state) {
		return HiLoRound.restore(state);
	}

	@Override
	protected HiLoRound.State state(HiLoRound round) {
		return round.state();
	}

	@Override
	protected List<Card> newDeck() {
		return decks.newDeck();
	}

	// --- 정산 ---

	@Override
	protected List<Long> returned(HiLoRound round) {
		return round.settlement().returned();
	}

	@Override
	protected List<Long> payouts(HiLoRound round) {
		return round.settlement().payouts();
	}

	@Override
	protected Set<Integer> winners(HiLoRound round) {
		Set<Integer> winners = new TreeSet<>();
		for (HiLoSettlement.Pot pot : round.settlement().pots()) {
			pot.shares().forEach(share -> winners.add(share.seat()));
		}
		return winners;
	}

	@Override
	protected void recordPots(Hand<HiLoRound> hand) {
		long roundId = hand.row.id();
		List<HiLoSettlement.Pot> pots = hand.round.settlement().pots();
		for (int i = 0; i < pots.size(); i++) {
			HiLoSettlement.Pot pot = pots.get(i);
			hilo.insertPot(roundId, i + 1, pot.amount(), pot.fee());
			for (HiLoSettlement.Share share : pot.shares()) {
				hilo.insertPotShare(roundId, i + 1, hand.players.get(share.seat()).sessionPlayerId(), share.side(),
						share.amount());
			}
		}
	}

	// --- 화면 정보 ---

	@Override
	protected RoomView roomView(UUID requestId, Room current, Integer mySeatNo, List<SeatView> seats,
			Hand<HiLoRound> latest, long viewerId, long balance) {
		return new RoomView(requestId, current.id(), current.name(), current.hostUserId(), mySeatNo, seats,
				current.nextHandAt(), latest == null ? null : handView(latest, viewerId), balance);
	}

	private HandView handView(Hand<HiLoRound> hand, long viewerId) {
		HiLoRound round = hand.round;
		HiLoSettlement settlement = round.settlement();
		int me = hand.seatOf(viewerId);
		List<PlayerView> players = new ArrayList<>();
		for (int seat = 0; seat < hand.players.size(); seat++) {
			Player player = hand.players.get(seat);
			List<Card> up = round.upCards(seat);
			List<Card> down = round.downCardsFor(me, seat);
			String handName = null;
			String lowName = null;
			if (down.size() == round.downCount(seat)) {
				List<Card> all = new ArrayList<>(up);
				all.addAll(down);
				handName = all.isEmpty() ? null : PokerHand.evaluate(all).category().label();
				lowName = LowHand.best(all).map(LowHand::label).orElse(null);
			}
			String openHandName = up.isEmpty() ? null : PokerHand.evaluate(up).category().label();
			boolean settled = round.phase() == HiLoRound.Phase.SETTLED;
			players.add(new PlayerView(player.seatNo(), player.userId(), round.stack(seat), round.streetBet(seat),
					round.contributed(seat), round.folded(seat), up, round.downCount(seat), down,
					round.phase() != HiLoRound.Phase.CHOICE || round.hasChosen(seat), handName, lowName, openHandName,
					round.hasDeclared(seat), seat == me || settled ? round.declaration(seat) : null,
					settlement == null ? null : settlement.payouts().get(seat)));
		}
		Map<SevenPokerAction, Long> myActions = new LinkedHashMap<>();
		if (me >= 0) {
			for (SevenPokerAction action : round.allowedActions(me)) {
				myActions.put(action, round.amountFor(me, action));
			}
		}
		List<PotView> pots = settlement == null ? List.of()
				: settlement.pots().stream()
						.map(pot -> new PotView(pot.amount(), pot.fee(), pot.shares().stream()
								.map(share -> new ShareView(hand.players.get(share.seat()).seatNo(), share.side(),
										share.amount()))
								.toList()))
						.toList();
		Integer actorSeatNo = round.actor() >= 0 ? hand.players.get(round.actor()).seatNo() : null;
		GameSessionRepository.Round row = hand.row;
		return new HandView(row.id(), row.roundNo(), row.version(), round.phase(), round.street(), actorSeatNo,
				hand.deadline, round.pot(), round.currentBet(), round.raises(), players,
				myActions, round.showdown(), pots);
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
		rules.put("decks", SevenPokerRules.DECKS);
		rules.put("seats", Map.of("min", SevenPokerRules.MIN_SEATS, "max", SevenPokerRules.MAX_SEATS));
		rules.put("ante", SevenPokerRules.ANTE);
		rules.put("bringIn", SevenPokerRules.BRING_IN);
		rules.put("unit", SevenPokerRules.UNIT);
		rules.put("maxRaises", SevenPokerRules.MAX_RAISES);
		rules.put("feePercent", SevenPokerRules.FEE_PERCENT);
		rules.put("minBuyIn", SevenPokerRules.MIN_BUY_IN);
		rules.put("seconds", Map.of("bet", SevenPokerRules.BET_SECONDS, "choice", SevenPokerRules.CHOICE_SECONDS,
				"declare", DECLARE_SECONDS));
		rules.put("lowHand", "DISTINCT_RANKS_ACE_LOW_NO_QUALIFIER");
		rules.put("swing", "MUST_WIN_BOTH");
		rules.put("hands", "KOREAN");
		return mapper.writeValueAsString(rules);
	}
}
