package com.voicedeal.blackjack;

import java.util.ArrayList;
import java.util.List;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;

/** 플레이어 손 하나. 더블하면 걸린 금액이 두 배가 되고, 스플릿하면 원 베팅과 같은 금액의 새 손이 생긴다. */
public final class PlayerHand {

	private final List<Card> cards = new ArrayList<>(4);
	private final boolean fromSplit;
	private final boolean splitAces;
	private long stake;
	private boolean doubled;
	private boolean done;

	PlayerHand(long stake, boolean fromSplit, boolean splitAces) {
		this.stake = stake;
		this.fromSplit = fromSplit;
		this.splitAces = splitAces;
	}

	static PlayerHand restore(BlackjackRound.HandState state) {
		PlayerHand hand = new PlayerHand(state.stake(), state.fromSplit(), state.splitAces());
		hand.cards.addAll(state.cards());
		hand.doubled = state.doubled();
		hand.done = state.done();
		return hand;
	}

	BlackjackRound.HandState state() {
		return new BlackjackRound.HandState(cards(), stake, fromSplit, splitAces, doubled, done);
	}

	void add(Card card) {
		cards.add(card);
	}

	Card removeSecond() {
		return cards.remove(1);
	}

	void doubleStake() {
		stake *= 2;
		doubled = true;
	}

	void finish() {
		done = true;
	}

	public List<Card> cards() {
		return List.copyOf(cards);
	}

	public long stake() {
		return stake;
	}

	public boolean doubled() {
		return doubled;
	}

	public boolean fromSplit() {
		return fromSplit;
	}

	public boolean splitAces() {
		return splitAces;
	}

	public boolean done() {
		return done;
	}

	public HandValue value() {
		return HandValue.of(cards);
	}

	/** 스플릿한 손의 21은 블랙잭이 아니다. */
	public boolean blackjack() {
		return !fromSplit && HandValue.natural(cards);
	}

	/** 10·J·Q·K는 모두 10이라 서로 스플릿할 수 있다. */
	boolean pair() {
		return cards.size() == 2 && cards.get(0).rank().value() == cards.get(1).rank().value();
	}

	boolean pairOfAces() {
		return pair() && cards.get(0).rank() == Rank.ACE;
	}
}
