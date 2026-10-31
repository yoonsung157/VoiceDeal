package com.voicedeal.blackjack;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.card.Rank;

/**
 * 블랙잭 한 판의 진행 상태. 여러 요청에 걸쳐 진행되므로 행동마다 카드 공급원을 받는다.
 * 카드를 어떻게 보관해 다음 요청에서 이어 쓸지는 API 계층이 정한다.
 * 숨은 딜러 카드는 {@link #visibleDealerCards()}로만 공개해 화면·응답에 새지 않게 한다.
 */
public final class BlackjackRound {

	public enum Phase {
		/** 딜러 업카드가 A라 보험 여부를 기다린다. */
		INSURANCE,
		PLAYER_TURN,
		SETTLED
	}

	/** 요청 사이에 저장하는 손 상태. 숨은 카드가 들어 있어 응답으로 내보내지 않는다. */
	public record HandState(List<Card> cards, long stake, boolean fromSplit, boolean splitAces, boolean doubled,
			boolean done) {
	}

	/** 요청 사이에 저장하는 판 전체 상태. settlement는 정산 전이면 null이다. */
	public record State(long baseStake, Phase phase, int activeHand, boolean holeRevealed, long insuranceStake,
			List<HandState> hands, List<Card> dealer, BlackjackSettlement settlement) {
	}

	private final long baseStake;
	private final List<PlayerHand> hands = new ArrayList<>(BlackjackRules.MAX_HANDS);
	private final List<Card> dealer = new ArrayList<>(6);
	private Phase phase;
	private int active;
	private boolean holeRevealed;
	private long insuranceStake;
	private BlackjackSettlement settlement;

	private BlackjackRound(long baseStake) {
		this.baseStake = baseStake;
	}

	/** 플레이어 → 딜러 업카드 → 플레이어 → 딜러 홀카드 순으로 나눈다. */
	public static BlackjackRound deal(long stake, CardSource source) {
		BlackjackRules.validateStake(stake);
		BlackjackRound round = new BlackjackRound(stake);
		PlayerHand hand = new PlayerHand(stake, false, false);
		round.hands.add(hand);
		hand.add(source.draw());
		round.dealer.add(source.draw());
		hand.add(source.draw());
		round.dealer.add(source.draw());

		if (round.upCard().rank() == Rank.ACE) {
			round.phase = Phase.INSURANCE;
		}
		else {
			round.afterInsurance();
		}
		return round;
	}

	public void insure(boolean take) {
		require(Phase.INSURANCE);
		if (take) {
			insuranceStake = BlackjackRules.insuranceAmount(baseStake);
		}
		afterInsurance();
	}

	public void hit(CardSource source) {
		PlayerHand hand = requireAction(BlackjackAction.HIT);
		hand.add(source.draw());
		if (hand.value().total() >= 21) {
			hand.finish();
			advance(source);
		}
	}

	public void stand(CardSource source) {
		PlayerHand hand = requireAction(BlackjackAction.STAND);
		hand.finish();
		advance(source);
	}

	/** 한 장만 더 받고 그 손을 끝낸다. 걸린 금액은 두 배가 된다. */
	public void doubleDown(CardSource source) {
		PlayerHand hand = requireAction(BlackjackAction.DOUBLE);
		hand.doubleStake();
		hand.add(source.draw());
		hand.finish();
		advance(source);
	}

	/**
	 * 두 손으로 나누고 첫 손에 두 번째 카드를 준다. 둘째 손의 카드는 첫 손이 끝난 뒤 준다(실제 딜링 순서).
	 * 에이스를 나누면 손마다 한 장씩만 받고 끝난다.
	 */
	public void split(CardSource source) {
		PlayerHand original = requireAction(BlackjackAction.SPLIT);
		boolean aces = original.pairOfAces();
		PlayerHand first = new PlayerHand(baseStake, true, aces);
		PlayerHand second = new PlayerHand(baseStake, true, aces);
		second.add(original.removeSecond());
		first.add(original.cards().get(0));
		hands.set(0, first);
		hands.add(second);
		active = 0;
		dealSecondCard(first, source);
		if (first.done()) {
			advance(source);
		}
	}

	public State state() {
		return new State(baseStake, phase, active, holeRevealed, insuranceStake,
				hands.stream().map(PlayerHand::state).toList(), List.copyOf(dealer), settlement);
	}

	public static BlackjackRound restore(State state) {
		BlackjackRound round = new BlackjackRound(state.baseStake());
		state.hands().forEach(hand -> round.hands.add(PlayerHand.restore(hand)));
		round.dealer.addAll(state.dealer());
		round.phase = state.phase();
		round.active = state.activeHand();
		round.holeRevealed = state.holeRevealed();
		round.insuranceStake = state.insuranceStake();
		round.settlement = state.settlement();
		return round;
	}

	public Set<BlackjackAction> allowedActions() {
		if (phase == Phase.INSURANCE) {
			return EnumSet.of(BlackjackAction.INSURE, BlackjackAction.DECLINE_INSURANCE);
		}
		if (phase != Phase.PLAYER_TURN) {
			return EnumSet.noneOf(BlackjackAction.class);
		}
		PlayerHand hand = hands.get(active);
		Set<BlackjackAction> actions = EnumSet.of(BlackjackAction.HIT, BlackjackAction.STAND);
		if (hand.cards().size() == 2) {
			actions.add(BlackjackAction.DOUBLE);
			if (hands.size() < BlackjackRules.MAX_HANDS && hand.pair()) {
				actions.add(BlackjackAction.SPLIT);
			}
		}
		return actions;
	}

	private void afterInsurance() {
		// 피크: 딜러 블랙잭은 업카드가 A·10일 때만 가능하므로, 지금 홀카드를 확인해 블랙잭이면 바로 끝낸다.
		if (HandValue.natural(dealer) || hands.get(0).blackjack()) {
			hands.get(0).finish();
			holeRevealed = true;
			settle();
			return;
		}
		phase = Phase.PLAYER_TURN;
	}

	private void dealSecondCard(PlayerHand hand, CardSource source) {
		hand.add(source.draw());
		if (hand.splitAces() || hand.value().total() == 21) {
			hand.finish();
		}
	}

	/** 다음 손으로 넘어가고, 남은 손이 없으면 딜러가 진행한 뒤 정산한다. */
	private void advance(CardSource source) {
		while (active < hands.size() && hands.get(active).done()) {
			active++;
			if (active < hands.size() && hands.get(active).cards().size() == 1) {
				dealSecondCard(hands.get(active), source);
			}
		}
		if (active < hands.size()) {
			return;
		}
		active = hands.size() - 1;
		playDealer(source);
		settle();
	}

	/** H17: 17 미만이거나 소프트 17이면 받는다. 모든 손이 버스트면 딜러는 받지 않는다. */
	private void playDealer(CardSource source) {
		holeRevealed = true;
		if (hands.stream().allMatch(hand -> hand.value().bust())) {
			return;
		}
		while (dealerDraws(HandValue.of(dealer))) {
			dealer.add(source.draw());
		}
	}

	static boolean dealerDraws(HandValue value) {
		return value.total() < 17 || (value.total() == 17 && value.soft());
	}

	private void settle() {
		boolean dealerBlackjack = HandValue.natural(dealer);
		HandValue dealerValue = HandValue.of(dealer);
		List<BlackjackSettlement.HandResult> results = new ArrayList<>(hands.size());
		for (PlayerHand hand : hands) {
			HandOutcome outcome = outcome(hand, dealerBlackjack, dealerValue);
			results.add(new BlackjackSettlement.HandResult(hand.stake(), outcome,
					BlackjackRules.payout(outcome, hand.stake())));
		}
		// 보험은 딜러 블랙잭이면 2:1(원금 포함 3배)을 받는다.
		long insurancePayout = dealerBlackjack ? insuranceStake * 3 : 0;
		settlement = new BlackjackSettlement(results, insuranceStake, insurancePayout);
		phase = Phase.SETTLED;
	}

	static HandOutcome outcome(PlayerHand hand, boolean dealerBlackjack, HandValue dealerValue) {
		HandValue value = hand.value();
		if (hand.blackjack()) {
			return dealerBlackjack ? HandOutcome.PUSH : HandOutcome.BLACKJACK;
		}
		if (dealerBlackjack || value.bust()) {
			return HandOutcome.LOSE;
		}
		if (dealerValue.bust() || value.total() > dealerValue.total()) {
			return HandOutcome.WIN;
		}
		return value.total() == dealerValue.total() ? HandOutcome.PUSH : HandOutcome.LOSE;
	}

	private void require(Phase expected) {
		if (phase != expected) {
			throw new IllegalStateException("expected " + expected + " but was " + phase);
		}
	}

	private PlayerHand requireAction(BlackjackAction action) {
		if (!allowedActions().contains(action)) {
			throw new IllegalStateException(action + " is not allowed now: " + allowedActions());
		}
		return hands.get(active);
	}

	private Card upCard() {
		return dealer.get(0);
	}

	public Phase phase() {
		return phase;
	}

	public long baseStake() {
		return baseStake;
	}

	public long insuranceStake() {
		return insuranceStake;
	}

	public List<PlayerHand> hands() {
		return List.copyOf(hands);
	}

	/** 진행 중인 손의 번호. 정산 뒤에는 마지막 손을 가리킨다. */
	public int activeHand() {
		return active;
	}

	public boolean holeRevealed() {
		return holeRevealed;
	}

	/** 홀카드가 공개되기 전에는 업카드만 돌려준다. */
	public List<Card> visibleDealerCards() {
		return holeRevealed ? List.copyOf(dealer) : List.of(upCard());
	}

	/** 정산 전이면 null. */
	public BlackjackSettlement settlement() {
		return settlement;
	}
}
