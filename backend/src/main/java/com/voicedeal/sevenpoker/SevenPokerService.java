package com.voicedeal.sevenpoker;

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

import com.voicedeal.card.Card;
import com.voicedeal.card.CardStack;
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.poker.PokerTableRepository.Room;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 세븐 포커 방과 판. 방·잠금·정산 기록은 {@link com.voicedeal.poker.PokerRoomService}, 초이스·베팅은 {@link StudPokerService}에 있고
 * 여기에는 세븐 포커 정산(팟마다 한 사람)과 화면 정보만 있다.
 * 시간 초과와 다음 판 자동 시작은 {@link SevenPokerScheduler}가 1초마다 부른다.
 */
@Service
@Profile("!skeleton")
public class SevenPokerService extends StudPokerService<SevenPokerRound, SevenPokerRound.State, SevenPokerService.RoomView> {

	static final String GAME_TYPE = "SEVEN_POKER";
	/** 판이 끝나고 다음 판을 자동으로 시작하기까지의 시간. */
	static final int NEXT_HAND_SECONDS = 5;
	static final int RULES_VERSION = 1;

	/**
	 * 판에 참여한 사람. downCards는 보는 사람에게 보이는 숨은 카드만 담는다(본인, 끝까지 간 판의 남은 사람).
	 * handName은 모든 카드가 보일 때의 족보, openHandName은 공개 카드만의 족보다. payout은 정산 뒤에만 채운다.
	 */
	public record PlayerView(int seatNo, long userId, long stack, long streetBet, long contributed, boolean folded,
			List<Card> upCards, int downCount, List<Card> downCards, boolean chosen, String handName,
			String openHandName, Long payout) {
	}

	public record PotView(long amount, long fee, int winnerSeatNo) {
	}

	/** myActions는 보는 사람이 지금 할 수 있는 행동과 실제로 낼 칩이다(차례가 아니면 비어 있음). */
	public record HandView(long roundId, int roundNo, long version, SevenPokerRound.Phase phase, int street,
			Integer actorSeatNo, Instant deadlineAt, long pot, long currentBet, int raises, List<PlayerView> players,
			Map<SevenPokerAction, Long> myActions, boolean showdown, List<PotView> pots) {
	}

	/** hand는 가장 최근 판(진행 중이거나 막 끝난 판). 없으면 null. mySeatNo는 앉아 있지 않으면 null. */
	public record RoomView(UUID requestId, long roomId, String name, long hostUserId, Integer mySeatNo,
			List<SeatView> seats, Instant nextHandAt, HandView hand, long balance) {
	}

	private final SevenPokerRepository sevenPoker;
	private final SevenPokerDeckFactory decks;
	private final String rulesSnapshot;

	public SevenPokerService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			SevenPokerRepository poker, ChipTransactionRepository transactions, SevenPokerDeckFactory decks,
			ObjectMapper mapper, SevenPokerNotifier notifier) {
		super(users, requests, sessions, poker, transactions, mapper, notifier,
				new Game(GAME_TYPE, "세븐 포커", SevenPokerRules.MIN_SEATS, SevenPokerRules.MAX_SEATS,
						SevenPokerRules.MIN_BUY_IN, "1,000칩 이상 있어야 앉을 수 있습니다.", NEXT_HAND_SECONDS,
						SevenPokerRules.BET_SECONDS, SevenPokerRules.CHOICE_SECONDS, SevenPokerRules.IDLE_ROOM_MINUTES,
						"SEVEN_POKER_ANTE"),
				RoomView.class, SevenPokerRound.State.class);
		this.sevenPoker = poker;
		this.decks = decks;
		this.rulesSnapshot = buildRulesSnapshot();
	}

	// --- 엔진 ---

	@Override
	protected SevenPokerRound dealRound(List<Long> stacks, CardStack deck) {
		return SevenPokerRound.deal(stacks, deck);
	}

	@Override
	protected SevenPokerRound restore(SevenPokerRound.State state) {
		return SevenPokerRound.restore(state);
	}

	@Override
	protected SevenPokerRound.State state(SevenPokerRound round) {
		return round.state();
	}

	@Override
	protected List<Card> newDeck() {
		return decks.newDeck();
	}

	// --- 정산 ---

	@Override
	protected List<Long> returned(SevenPokerRound round) {
		return round.settlement().returned();
	}

	@Override
	protected List<Long> payouts(SevenPokerRound round) {
		return round.settlement().payouts();
	}

	@Override
	protected Set<Integer> winners(SevenPokerRound round) {
		Set<Integer> winners = new TreeSet<>();
		for (PotSettlement.Pot pot : round.settlement().pots()) {
			winners.add(pot.winner());
		}
		return winners;
	}

	@Override
	protected void recordPots(Hand<SevenPokerRound> hand) {
		List<PotSettlement.Pot> pots = hand.round.settlement().pots();
		for (int i = 0; i < pots.size(); i++) {
			PotSettlement.Pot pot = pots.get(i);
			sevenPoker.insertPot(hand.row.id(), i + 1, pot.amount(), pot.fee(),
					hand.players.get(pot.winner()).sessionPlayerId());
		}
	}

	// --- 화면 정보 ---

	@Override
	protected RoomView roomView(UUID requestId, Room current, Integer mySeatNo, List<SeatView> seats,
			Hand<SevenPokerRound> latest, long viewerId, long balance) {
		return new RoomView(requestId, current.id(), current.name(), current.hostUserId(), mySeatNo, seats,
				current.nextHandAt(), latest == null ? null : handView(latest, viewerId), balance);
	}

	private HandView handView(Hand<SevenPokerRound> hand, long viewerId) {
		SevenPokerRound round = hand.round;
		PotSettlement settlement = round.settlement();
		int me = hand.seatOf(viewerId);
		List<PlayerView> players = new ArrayList<>();
		for (int seat = 0; seat < hand.players.size(); seat++) {
			Player player = hand.players.get(seat);
			List<Card> up = round.upCards(seat);
			List<Card> down = round.downCardsFor(me, seat);
			String handName = null;
			if (down.size() == round.downCount(seat)) {
				List<Card> all = new ArrayList<>(up);
				all.addAll(down);
				handName = all.isEmpty() ? null : PokerHand.evaluate(all).category().label();
			}
			String openHandName = up.isEmpty() ? null : PokerHand.evaluate(up).category().label();
			players.add(new PlayerView(player.seatNo(), player.userId(), round.stack(seat), round.streetBet(seat),
					round.contributed(seat), round.folded(seat), up, round.downCount(seat), down,
					round.phase() != SevenPokerRound.Phase.CHOICE || round.hasChosen(seat), handName, openHandName,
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
						.map(pot -> new PotView(pot.amount(), pot.fee(), hand.players.get(pot.winner()).seatNo()))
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
		rules.put("seconds", Map.of("bet", SevenPokerRules.BET_SECONDS, "choice", SevenPokerRules.CHOICE_SECONDS));
		rules.put("hands", "KOREAN");
		return mapper.writeValueAsString(rules);
	}
}
