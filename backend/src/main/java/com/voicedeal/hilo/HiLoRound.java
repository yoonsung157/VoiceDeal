package com.voicedeal.hilo;

import static com.voicedeal.sevenpoker.SevenPokerRules.strength;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.sevenpoker.PokerHand;
import com.voicedeal.sevenpoker.SevenPokerAction;
import com.voicedeal.sevenpoker.SevenPokerRules;

/**
 * 하이로우 한 판의 진행 상태. 진행과 베팅은 세븐 포커와 같고(좌석은 0부터 차례 순서), 히든 베팅이 끝나면
 * 남은 사람이 모두 동시에 하이·로우·스윙을 선언한 뒤 {@link HiLoSettlement}로 정산한다. 혼자 남으면 선언 없이 이긴다.
 * 4장을 받아 동시에 버리기·초이스(공개할 카드)를 고르고, 4·5·6구는 공개 카드, 7구(히든)는 숨긴 카드를 받으며
 * 4구부터 히든까지 베팅 라운드가 4번 있다. 라운드마다 공개 카드가 가장 높은 사람이 먼저 행동한다.
 * 카드 공급원은 블랙잭처럼 행동마다 받으며, 남은 덱을 어떻게 보관할지는 API 계층이 정한다.
 * 숨은 카드는 {@link #downCardsFor}로만 꺼내 본인 외에는 새지 않게 한다.
 */
public final class HiLoRound {

	public enum Phase {
		/** 모두 버릴 카드와 공개할 카드를 고르는 중이다. */
		CHOICE,
		BETTING,
		/** 남은 사람이 모두 하이·로우·스윙을 고르는 중이다(동시에, 정산 전까지 서로 모름). */
		DECLARE,
		SETTLED
	}

	/** 요청 사이에 저장하는 좌석 상태. 숨은 카드가 들어 있어 응답으로 그대로 내보내지 않는다. */
	public record SeatState(long stack, long contributed, long streetBet, List<Card> down, List<Card> up,
			Integer discard, Integer open, boolean folded) {
	}

	/** 요청 사이에 저장하는 판 전체 상태. 정산 전이면 settlement는 null, 행동할 사람이 없으면 actor는 -1이다. */
	public record State(Phase phase, int street, int actor, long currentBet, int raises, List<Integer> pending,
			List<SeatState> seats, boolean showdown, List<Declaration> declarations, HiLoSettlement settlement) {
	}

	private static final Comparator<Card> LOW_FIRST = Comparator.<Card>comparingInt(card -> strength(card.rank()))
			.thenComparingInt(card -> strength(card.suit()));

	private static final class Seat {
		long stack;
		long contributed;
		long streetBet;
		final List<Card> down = new ArrayList<>(5);
		final List<Card> up = new ArrayList<>(4);
		Integer discard;
		Integer open;
		boolean folded;

		boolean canAct() {
			return !folded && stack > 0;
		}

		List<Card> all() {
			List<Card> cards = new ArrayList<>(up);
			cards.addAll(down);
			return cards;
		}
	}

	private final List<Seat> seats = new ArrayList<>(SevenPokerRules.MAX_SEATS);
	private final Set<Integer> pending = new TreeSet<>();
	private Phase phase;
	private int street;
	private int actor = -1;
	private long currentBet;
	private int raises;
	private boolean showdown;
	private final List<Declaration> declarations = new ArrayList<>();
	private HiLoSettlement settlement;

	private HiLoRound() {
	}

	/** 모두 앤티를 내고 4장씩 받는다. 한 장씩 좌석 순서대로 돌린다. */
	public static HiLoRound deal(List<Long> stacks, CardSource source) {
		if (stacks.size() < SevenPokerRules.MIN_SEATS || stacks.size() > SevenPokerRules.MAX_SEATS) {
			throw new IllegalArgumentException("seats: " + stacks.size());
		}
		HiLoRound round = new HiLoRound();
		for (long stack : stacks) {
			if (stack < SevenPokerRules.ANTE) {
				throw new IllegalArgumentException("stack below ante: " + stack);
			}
			Seat seat = new Seat();
			seat.stack = stack - SevenPokerRules.ANTE;
			seat.contributed = SevenPokerRules.ANTE;
			round.seats.add(seat);
		}
		for (int i = 0; i < SevenPokerRules.FIRST_CARDS; i++) {
			for (Seat seat : round.seats) {
				seat.down.add(source.draw());
			}
		}
		round.phase = Phase.CHOICE;
		round.street = SevenPokerRules.FIRST_CARDS - 1;
		return round;
	}

	public static HiLoRound restore(State state) {
		HiLoRound round = new HiLoRound();
		for (SeatState saved : state.seats()) {
			Seat seat = new Seat();
			seat.stack = saved.stack();
			seat.contributed = saved.contributed();
			seat.streetBet = saved.streetBet();
			seat.down.addAll(saved.down());
			seat.up.addAll(saved.up());
			seat.discard = saved.discard();
			seat.open = saved.open();
			seat.folded = saved.folded();
			round.seats.add(seat);
		}
		round.pending.addAll(state.pending());
		round.phase = state.phase();
		round.street = state.street();
		round.actor = state.actor();
		round.currentBet = state.currentBet();
		round.raises = state.raises();
		round.showdown = state.showdown();
		if (state.declarations() != null) {
			round.declarations.addAll(state.declarations());
		}
		round.settlement = state.settlement();
		return round;
	}

	public State state() {
		List<SeatState> saved = seats.stream()
				.map(seat -> new SeatState(seat.stack, seat.contributed, seat.streetBet, List.copyOf(seat.down),
						List.copyOf(seat.up), seat.discard, seat.open, seat.folded))
				.toList();
		return new State(phase, street, actor, currentBet, raises, List.copyOf(pending), saved, showdown,
				new ArrayList<>(declarations), settlement);
	}

	// --- 초이스 ---

	/** 처음 받은 4장 중 버릴 카드와 공개할 카드를 고른다. 모두 고르면 4구를 돌리고 베팅을 시작한다. */
	public void choose(int seat, int discard, int open, CardSource source) {
		require(Phase.CHOICE);
		Seat chooser = seat(seat);
		if (chooser.discard != null) {
			throw new IllegalStateException("already chosen: " + seat);
		}
		if (discard == open || discard < 0 || open < 0 || discard >= chooser.down.size()
				|| open >= chooser.down.size()) {
			throw new IllegalArgumentException("choice: " + discard + ", " + open);
		}
		chooser.discard = discard;
		chooser.open = open;
		if (seats.stream().allMatch(s -> s.discard != null)) {
			finishChoice(source);
		}
	}

	/** 초이스 제한 시간이 지나면 아직 고르지 않은 사람은 가장 낮은 카드를 버리고 그다음 낮은 카드를 공개한다. */
	public void timeoutChoice(CardSource source) {
		require(Phase.CHOICE);
		for (Seat seat : seats) {
			if (seat.discard == null) {
				List<Card> sorted = new ArrayList<>(seat.down);
				sorted.sort(LOW_FIRST);
				seat.discard = seat.down.indexOf(sorted.get(0));
				seat.open = seat.down.indexOf(sorted.get(1));
			}
		}
		finishChoice(source);
	}

	public boolean hasChosen(int seat) {
		return seat(seat).discard != null;
	}

	private void finishChoice(CardSource source) {
		for (Seat seat : seats) {
			Card discarded = seat.down.get(seat.discard);
			Card opened = seat.down.get(seat.open);
			seat.down.remove(discarded);
			seat.down.remove(opened);
			seat.up.add(opened);
			seat.discard = null;
			seat.open = null;
		}
		nextStreet(source);
	}

	// --- 베팅 ---

	/** 지금 행동할 사람이 할 수 있는 행동. 차례가 아니면 비어 있다. */
	public Set<SevenPokerAction> allowedActions(int seat) {
		Set<SevenPokerAction> allowed = EnumSet.noneOf(SevenPokerAction.class);
		if (phase != Phase.BETTING || seat != actor) {
			return allowed;
		}
		Seat acting = seat(seat);
		long toCall = currentBet - acting.streetBet;
		if (toCall == 0) {
			allowed.addAll(EnumSet.of(SevenPokerAction.CHECK, SevenPokerAction.BBING, SevenPokerAction.QUARTER,
					SevenPokerAction.HALF, SevenPokerAction.FULL));
		}
		else {
			allowed.add(SevenPokerAction.CALL);
			if (raises < SevenPokerRules.MAX_RAISES && acting.stack > toCall) {
				allowed.addAll(EnumSet.of(SevenPokerAction.DDADANG, SevenPokerAction.QUARTER, SevenPokerAction.HALF,
						SevenPokerAction.FULL));
			}
		}
		allowed.add(SevenPokerAction.DIE);
		return allowed;
	}

	/**
	 * 이 행동으로 실제로 낼 칩. 남은 칩보다 많으면 남은 칩 전부(올인)다.
	 * 따당은 앞사람 베팅의 2배까지, 쿼터·하프·풀은 먼저 콜할 금액을 맞춘 판돈의 1/4·1/2·전부를 더 건다(100칩 단위 내림, 최소 100칩).
	 */
	public long amountFor(int seat, SevenPokerAction action) {
		Seat acting = seat(seat);
		long toCall = currentBet - acting.streetBet;
		long cost = switch (action) {
			case CHECK, DIE -> 0;
			case BBING -> SevenPokerRules.BRING_IN;
			case CALL -> toCall;
			case DDADANG -> currentBet * 2 - acting.streetBet;
			case QUARTER -> toCall + raiseBy(pot() + toCall, 4);
			case HALF -> toCall + raiseBy(pot() + toCall, 2);
			case FULL -> toCall + raiseBy(pot() + toCall, 1);
		};
		return Math.min(cost, acting.stack);
	}

	private static long raiseBy(long base, int divisor) {
		return Math.max(SevenPokerRules.UNIT, base / divisor / SevenPokerRules.UNIT * SevenPokerRules.UNIT);
	}

	public void act(int seat, SevenPokerAction action, CardSource source) {
		if (!allowedActions(seat).contains(action)) {
			throw new IllegalStateException(action + " not allowed for seat " + seat);
		}
		Seat acting = seat(seat);
		if (action == SevenPokerAction.DIE) {
			acting.folded = true;
			pending.remove(seat);
		}
		else {
			long put = amountFor(seat, action);
			acting.stack -= put;
			acting.contributed += put;
			acting.streetBet += put;
			if (acting.streetBet > currentBet) {
				if (currentBet > 0) {
					raises++;
				}
				currentBet = acting.streetBet;
				pending.clear();
				for (int other = 0; other < seats.size(); other++) {
					if (other != seat && seats.get(other).canAct()) {
						pending.add(other);
					}
				}
			}
			else {
				pending.remove(seat);
			}
		}
		advance(source);
	}

	/** 베팅 제한 시간이 지나면 체크할 수 있으면 체크, 아니면 다이한다. 연결이 끊긴 사람도 같다. */
	public void timeout(CardSource source) {
		require(Phase.BETTING);
		SevenPokerAction action = allowedActions(actor).contains(SevenPokerAction.CHECK) ? SevenPokerAction.CHECK
				: SevenPokerAction.DIE;
		act(actor, action, source);
	}

	private void advance(CardSource source) {
		if (seats.stream().filter(seat -> !seat.folded).count() == 1) {
			settle(false);
			return;
		}
		if (!pending.isEmpty()) {
			actor = nextPending(actor);
			return;
		}
		if (street == SevenPokerRules.LAST_STREET) {
			startDeclare();
			return;
		}
		nextStreet(source);
	}

	/** 다음 카드를 돌리고 베팅 라운드를 연다. 행동할 수 있는 사람이 한 명 이하면 남은 카드를 모두 돌리고 공개한다. */
	private void nextStreet(CardSource source) {
		street++;
		dealStreet(source);
		currentBet = 0;
		raises = 0;
		seats.forEach(seat -> seat.streetBet = 0);
		List<Integer> canAct = new ArrayList<>();
		for (int i = 0; i < seats.size(); i++) {
			if (seats.get(i).canAct()) {
				canAct.add(i);
			}
		}
		if (canAct.size() <= 1) {
			while (street < SevenPokerRules.LAST_STREET) {
				street++;
				dealStreet(source);
			}
			startDeclare();
			return;
		}
		phase = Phase.BETTING;
		pending.clear();
		pending.addAll(canAct);
		actor = canAct.stream()
				.max(Comparator.comparing(i -> PokerHand.evaluate(seats.get(i).up)))
				.orElseThrow();
	}

	private void dealStreet(CardSource source) {
		for (Seat seat : seats) {
			if (!seat.folded) {
				Card card = source.draw();
				if (street == SevenPokerRules.LAST_STREET) {
					seat.down.add(card);
				}
				else {
					seat.up.add(card);
				}
			}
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

	/** 남은 사람이 선언을 고르기 시작한다. */
	private void startDeclare() {
		phase = Phase.DECLARE;
		actor = -1;
		pending.clear();
		declarations.clear();
		for (int i = 0; i < seats.size(); i++) {
			declarations.add(null);
		}
	}

	// --- 선언 ---

	/** 로우는 숫자가 다른 5장이 있어야 선언할 수 있다(스윙도 같다). 모두 고르면 정산한다. */
	public void declare(int seat, Declaration declaration) {
		require(Phase.DECLARE);
		if (seat(seat).folded || declarations.get(seat) != null) {
			throw new IllegalStateException("cannot declare: " + seat);
		}
		if (declaration.low() && lowOf(seat) == null) {
			throw new IllegalArgumentException("no low hand: " + seat);
		}
		declarations.set(seat, declaration);
		boolean all = true;
		for (int i = 0; i < seats.size(); i++) {
			if (!seats.get(i).folded && declarations.get(i) == null) {
				all = false;
			}
		}
		if (all) {
			settle(true);
		}
	}

	/** 선언 제한 시간이 지나면 아직 고르지 않은 사람은 하이로 본다. */
	public void timeoutDeclare() {
		require(Phase.DECLARE);
		for (int i = 0; i < seats.size(); i++) {
			if (!seats.get(i).folded && declarations.get(i) == null) {
				declarations.set(i, Declaration.HIGH);
			}
		}
		settle(true);
	}

	public boolean hasDeclared(int seat) {
		return phase == Phase.DECLARE || phase == Phase.SETTLED ? declarations.size() > seat && declarations.get(seat) != null
				: false;
	}

	/** seat의 선언. 정산 뒤 또는 본인만 볼 수 있게 하는 것은 API 계층이 정한다. 선언이 없으면 null. */
	public Declaration declaration(int seat) {
		return declarations.size() > seat ? declarations.get(seat) : null;
	}

	private void settle(boolean showdown) {
		int n = seats.size();
		long[] contributed = new long[n];
		PokerHand[] highs = new PokerHand[n];
		LowHand[] lows = new LowHand[n];
		Declaration[] declared = new Declaration[n];
		for (int i = 0; i < n; i++) {
			Seat seat = seats.get(i);
			contributed[i] = seat.contributed;
			if (!seat.folded) {
				highs[i] = PokerHand.evaluate(seat.all());
				lows[i] = lowOf(i);
				declared[i] = showdown ? declarations.get(i) : null;
			}
		}
		settlement = HiLoSettlement.settle(contributed, highs, lows, declared);
		for (int i = 0; i < n; i++) {
			seats.get(i).stack += settlement.payouts().get(i);
		}
		this.showdown = showdown;
		phase = Phase.SETTLED;
		actor = -1;
		pending.clear();
	}

	/** seat의 로우 패(모든 카드 기준). 숫자가 다른 카드가 5장보다 적으면 null. */
	public LowHand lowOf(int seat) {
		return LowHand.best(seat(seat).all()).orElse(null);
	}

	// --- 조회 ---

	public Phase phase() {
		return phase;
	}

	/** 지금까지 받은 카드 장수 기준 단계. 초이스 중이면 3, 히든 베팅이면 7이다. */
	public int street() {
		return street;
	}

	public int actor() {
		return actor;
	}

	public long currentBet() {
		return currentBet;
	}

	public int raises() {
		return raises;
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

	public List<Card> upCards(int seat) {
		return List.copyOf(seat(seat).up);
	}

	public int downCount(int seat) {
		return seat(seat).down.size();
	}

	/** viewer가 볼 수 있는 seat의 숨은 카드. 본인 카드이거나 끝까지 간 판의 남은 사람 카드만 보인다. */
	public List<Card> downCardsFor(int viewer, int seat) {
		Seat target = seat(seat);
		boolean revealed = phase == Phase.SETTLED && showdown && !target.folded;
		return viewer == seat || revealed ? List.copyOf(target.down) : List.of();
	}

	public boolean showdown() {
		return showdown;
	}

	public HiLoSettlement settlement() {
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
