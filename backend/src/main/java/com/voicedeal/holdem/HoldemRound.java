package com.voicedeal.holdem;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;
import com.voicedeal.poker.PokerRound;
import com.voicedeal.poker.StandardHand;

/**
 * 노리밋 텍사스 홀덤 한 판의 진행 상태. 좌석은 0부터 시계 방향 순서이고 button이 딜러 버튼이다.
 * 버튼 왼쪽이 스몰·빅 블라인드(둘이면 버튼이 스몰 블라인드)이고, 프리플롭은 빅 블라인드 다음, 그 뒤 라운드는 버튼 다음 사람부터 행동한다.
 * 카드는 행동마다 공급원에서 받으며, 남은 덱을 어떻게 보관할지는 API 계층이 정한다.
 * 숨은 카드는 {@link #holeCardsFor}로만 꺼내 본인 외에는 새지 않게 한다.
 */
public final class HoldemRound implements PokerRound {

	public enum Phase {
		BETTING, SETTLED
	}

	/** 요청 사이에 저장하는 좌석 상태. 숨은 카드가 들어 있어 응답으로 그대로 내보내지 않는다. */
	public record SeatState(long stack, long contributed, long streetBet, List<Card> hole, boolean folded) {
	}

	/** 요청 사이에 저장하는 판 전체 상태. 정산 전이면 settlement는 null, 행동할 사람이 없으면 actor는 -1이다. */
	public record State(Phase phase, int street, int button, int smallBlind, int bigBlind, int actor, long currentBet,
			long minRaise, List<Integer> pending, List<SeatState> seats, List<Card> board, boolean showdown,
			HoldemPots settlement) {
	}

	private static final class Seat {
		long stack;
		long contributed;
		long streetBet;
		final List<Card> hole = new ArrayList<>(2);
		boolean folded;

		boolean canAct() {
			return !folded && stack > 0;
		}
	}

	/** 혼자 남아 이긴 판(보드가 5장이 아닐 수 있음)의 손 자리 채우기. 비교할 상대가 없으므로 아무 손이나 된다. */
	private static final StandardHand LONE_WINNER = StandardHand.evaluate5(List.of(new Card(Suit.CLUBS, Rank.TWO),
			new Card(Suit.DIAMONDS, Rank.THREE), new Card(Suit.HEARTS, Rank.FOUR), new Card(Suit.SPADES, Rank.FIVE),
			new Card(Suit.CLUBS, Rank.SEVEN)));

	private final List<Seat> seats = new ArrayList<>(HoldemRules.MAX_SEATS);
	private final Set<Integer> pending = new TreeSet<>();
	private final List<Card> board = new ArrayList<>(5);
	private Phase phase;
	private int street;
	private int button;
	private int smallBlind;
	private int bigBlind;
	private int actor = -1;
	private long currentBet;
	private long minRaise;
	private boolean showdown;
	private HoldemPots settlement;

	private HoldemRound() {
	}

	/** 블라인드를 내고 2장씩 받는다. 칩이 블라인드보다 적으면 남은 칩 전부를 낸다(올인). */
	public static HoldemRound deal(List<Long> stacks, int button, CardSource source) {
		if (stacks.size() < HoldemRules.MIN_SEATS || stacks.size() > HoldemRules.MAX_SEATS) {
			throw new IllegalArgumentException("seats: " + stacks.size());
		}
		if (button < 0 || button >= stacks.size()) {
			throw new IllegalArgumentException("button: " + button);
		}
		HoldemRound round = new HoldemRound();
		for (long stack : stacks) {
			if (stack <= 0) {
				throw new IllegalArgumentException("empty stack");
			}
			Seat seat = new Seat();
			seat.stack = stack;
			round.seats.add(seat);
		}
		int n = stacks.size();
		round.button = button;
		round.smallBlind = n == 2 ? button : (button + 1) % n;
		round.bigBlind = (round.smallBlind + 1) % n;
		round.post(round.smallBlind, HoldemRules.SMALL_BLIND);
		round.post(round.bigBlind, HoldemRules.BIG_BLIND);
		for (int i = 0; i < HoldemRules.HOLE_CARDS; i++) {
			for (int step = 0; step < n; step++) {
				round.seats.get((round.smallBlind + step) % n).hole.add(source.draw());
			}
		}
		round.phase = Phase.BETTING;
		round.street = 0;
		round.currentBet = HoldemRules.BIG_BLIND;
		round.minRaise = HoldemRules.BIG_BLIND;
		round.openBetting(round.bigBlind, source);
		return round;
	}

	private void post(int seat, long blind) {
		Seat s = seats.get(seat);
		long put = Math.min(blind, s.stack);
		s.stack -= put;
		s.contributed += put;
		s.streetBet += put;
	}

	public static HoldemRound restore(State state) {
		HoldemRound round = new HoldemRound();
		for (SeatState saved : state.seats()) {
			Seat seat = new Seat();
			seat.stack = saved.stack();
			seat.contributed = saved.contributed();
			seat.streetBet = saved.streetBet();
			seat.hole.addAll(saved.hole());
			seat.folded = saved.folded();
			round.seats.add(seat);
		}
		round.pending.addAll(state.pending());
		round.board.addAll(state.board());
		round.phase = state.phase();
		round.street = state.street();
		round.button = state.button();
		round.smallBlind = state.smallBlind();
		round.bigBlind = state.bigBlind();
		round.actor = state.actor();
		round.currentBet = state.currentBet();
		round.minRaise = state.minRaise();
		round.showdown = state.showdown();
		round.settlement = state.settlement();
		return round;
	}

	public State state() {
		List<SeatState> saved = seats.stream()
				.map(seat -> new SeatState(seat.stack, seat.contributed, seat.streetBet, List.copyOf(seat.hole),
						seat.folded))
				.toList();
		return new State(phase, street, button, smallBlind, bigBlind, actor, currentBet, minRaise, List.copyOf(pending),
				saved, List.copyOf(board), showdown, settlement);
	}

	// --- 베팅 ---

	/** 지금 행동할 사람이 할 수 있는 행동. 차례가 아니면 비어 있다. */
	public Set<HoldemAction> allowedActions(int seat) {
		Set<HoldemAction> allowed = EnumSet.noneOf(HoldemAction.class);
		if (phase != Phase.BETTING || seat != actor) {
			return allowed;
		}
		Seat acting = seat(seat);
		long toCall = currentBet - acting.streetBet;
		allowed.add(toCall == 0 ? HoldemAction.CHECK : HoldemAction.CALL);
		if (acting.stack > toCall) {
			allowed.add(HoldemAction.ALL_IN);
			if (acting.streetBet + acting.stack > minRaiseTo()) {
				allowed.add(HoldemAction.RAISE);
			}
		}
		allowed.add(HoldemAction.FOLD);
		return allowed;
	}

	/**
	 * 레이즈할 때 놓을 수 있는 가장 작은 총액(지금 베팅 + 마지막 레이즈 크기, 첫 베팅이면 빅 블라인드).
	 * 짧은 올인으로 금액이 단위에서 어긋나면 50칩 단위로 올린다.
	 */
	public long minRaiseTo() {
		long raw = currentBet + minRaise;
		return (raw + HoldemRules.UNIT - 1) / HoldemRules.UNIT * HoldemRules.UNIT;
	}

	/** seat가 놓을 수 있는 가장 큰 총액(남은 칩 전부). */
	public long maxRaiseTo(int seat) {
		Seat s = seat(seat);
		return s.streetBet + s.stack;
	}

	/** 콜·올인으로 실제로 낼 칩. 콜할 금액보다 칩이 적으면 남은 칩 전부다. 레이즈는 {@link #raiseCost}를 쓴다. */
	public long amountFor(int seat, HoldemAction action) {
		Seat acting = seat(seat);
		long toCall = currentBet - acting.streetBet;
		return switch (action) {
			case FOLD, CHECK -> 0;
			case CALL -> Math.min(toCall, acting.stack);
			case ALL_IN -> acting.stack;
			case RAISE -> minRaiseTo() - acting.streetBet;
		};
	}

	/** raiseTo(이번 라운드 총액)로 레이즈할 때 더 낼 칩. */
	public long raiseCost(int seat, long raiseTo) {
		return raiseTo - seat(seat).streetBet;
	}

	/** 레이즈 금액 검사. 가장 작은 레이즈 이상, 남은 칩 전부 미만, 50칩 단위여야 한다(전부면 올인으로 보낸다). */
	public boolean validRaise(int seat, long raiseTo) {
		return raiseTo >= minRaiseTo() && raiseTo < maxRaiseTo(seat) && raiseTo % HoldemRules.UNIT == 0;
	}

	/** raiseTo는 RAISE일 때만 쓴다. */
	public void act(int seat, HoldemAction action, long raiseTo, CardSource source) {
		if (!allowedActions(seat).contains(action)) {
			throw new IllegalStateException(action + " not allowed for seat " + seat);
		}
		if (action == HoldemAction.RAISE && !validRaise(seat, raiseTo)) {
			throw new IllegalArgumentException("raise to " + raiseTo);
		}
		Seat acting = seat(seat);
		if (action == HoldemAction.FOLD) {
			acting.folded = true;
			pending.remove(seat);
		}
		else {
			long put = switch (action) {
				case RAISE -> raiseCost(seat, raiseTo);
				default -> amountFor(seat, action);
			};
			acting.stack -= put;
			acting.contributed += put;
			acting.streetBet += put;
			pending.remove(seat);
			if (acting.streetBet > currentBet) {
				// 올렸으면 다른 사람이 다시 행동한다. 정식 레이즈 크기보다 작은 올인도 다시 레이즈할 수 있게 둔다(단순화).
				minRaise = Math.max(minRaise, acting.streetBet - currentBet);
				currentBet = acting.streetBet;
				pending.clear();
				for (int other = 0; other < seats.size(); other++) {
					if (other != seat && seats.get(other).canAct()) {
						pending.add(other);
					}
				}
			}
		}
		advance(seat, source);
	}

	/** 베팅 제한 시간이 지나면 체크할 수 있으면 체크, 아니면 폴드한다. 연결이 끊긴 사람도 같다. */
	public void timeout(CardSource source) {
		require(Phase.BETTING);
		act(actor, allowedActions(actor).contains(HoldemAction.CHECK) ? HoldemAction.CHECK : HoldemAction.FOLD, 0,
				source);
	}

	private void advance(int from, CardSource source) {
		if (seats.stream().filter(seat -> !seat.folded).count() == 1) {
			settle(false);
			return;
		}
		if (!pending.isEmpty()) {
			actor = nextPending(from);
			return;
		}
		if (street == HoldemRules.RIVER) {
			settle(true);
			return;
		}
		nextStreet(source);
	}

	/** 다음 보드 카드를 열고 베팅 라운드를 연다. */
	private void nextStreet(CardSource source) {
		street++;
		dealBoard(source);
		currentBet = 0;
		minRaise = HoldemRules.BIG_BLIND;
		seats.forEach(seat -> seat.streetBet = 0);
		openBetting(button, source);
	}

	/**
	 * from 다음 사람부터 차례를 연다. 행동할 수 있는 사람이 한 명 이하이고 그 사람이 더 낼 것이 없으면(나머지가 모두 올인)
	 * 남은 보드를 모두 열고 바로 정산한다.
	 */
	private void openBetting(int from, CardSource source) {
		List<Integer> canAct = new ArrayList<>();
		for (int i = 0; i < seats.size(); i++) {
			if (seats.get(i).canAct()) {
				canAct.add(i);
			}
		}
		pending.clear();
		boolean mustCall = canAct.size() == 1 && seats.get(canAct.get(0)).streetBet < currentBet;
		if (canAct.size() <= 1 && !mustCall) {
			while (street < HoldemRules.RIVER) {
				street++;
				dealBoard(source);
			}
			settle(true);
			return;
		}
		pending.addAll(canAct);
		actor = nextPending(from);
	}

	private void dealBoard(CardSource source) {
		int cards = street == 1 ? 3 : 1;
		for (int i = 0; i < cards; i++) {
			board.add(source.draw());
		}
	}

	private int nextPending(int from) {
		for (int step = 1; step <= seats.size(); step++) {
			int seat = (from + step) % seats.size();
			if (pending.contains(seat)) {
				return seat;
			}
		}
		throw new IllegalStateException("no pending seat");
	}

	private void settle(boolean showdown) {
		long[] contributed = new long[seats.size()];
		StandardHand[] hands = new StandardHand[seats.size()];
		for (int i = 0; i < seats.size(); i++) {
			Seat seat = seats.get(i);
			contributed[i] = seat.contributed;
			if (!seat.folded) {
				// 혼자 남아 이긴 판은 보드가 5장이 아닐 수 있다. 그때는 손을 비교하지 않으니 자리만 채운다.
				hands[i] = board.size() == 5 ? StandardHand.best(all(seat)) : LONE_WINNER;
			}
		}
		settlement = HoldemPots.settle(contributed, hands, button);
		for (int i = 0; i < seats.size(); i++) {
			seats.get(i).stack += settlement.payouts().get(i);
		}
		this.showdown = showdown;
		phase = Phase.SETTLED;
		actor = -1;
		pending.clear();
	}

	private List<Card> all(Seat seat) {
		List<Card> cards = new ArrayList<>(seat.hole);
		cards.addAll(board);
		return cards;
	}

	// --- 조회 ---

	public Phase phase() {
		return phase;
	}

	/** 프리플롭 0, 플롭 1, 턴 2, 리버 3. */
	public int street() {
		return street;
	}

	public int actor() {
		return actor;
	}

	public int button() {
		return button;
	}

	public int smallBlind() {
		return smallBlind;
	}

	public int bigBlind() {
		return bigBlind;
	}

	public long currentBet() {
		return currentBet;
	}

	public int seatCount() {
		return seats.size();
	}

	public long stack(int seat) {
		return seat(seat).stack;
	}

	public long contributed(int seat) {
		return seat(seat).contributed;
	}

	public long streetBet(int seat) {
		return seat(seat).streetBet;
	}

	public boolean folded(int seat) {
		return seat(seat).folded;
	}

	public long pot() {
		return seats.stream().mapToLong(seat -> seat.contributed).sum();
	}

	public List<Card> board() {
		return List.copyOf(board);
	}

	/** viewer가 볼 수 있는 seat의 홀 카드. 본인 카드이거나 끝까지 간 판(쇼다운)의 남은 사람 카드만 보인다. */
	public List<Card> holeCardsFor(int viewer, int seat) {
		Seat target = seat(seat);
		boolean revealed = phase == Phase.SETTLED && showdown && !target.folded;
		return viewer == seat || revealed ? List.copyOf(target.hole) : List.of();
	}

	/** seat의 지금 족보(보드가 3장 이상일 때). 본인이나 쇼다운에서만 쓴다. */
	public StandardHand.Category handOf(int seat) {
		if (board.size() < 3) {
			return null;
		}
		return StandardHand.best(all(seat(seat))).category();
	}

	public boolean showdown() {
		return showdown;
	}

	public HoldemPots settlement() {
		return settlement;
	}

	private Seat seat(int seat) {
		if (seat < 0 || seat >= seats.size()) {
			throw new IllegalArgumentException("seat: " + seat);
		}
		return seats.get(seat);
	}

	private void require(Phase expected) {
		if (phase != expected) {
			throw new IllegalStateException("phase is " + phase + ", expected " + expected);
		}
	}
}
