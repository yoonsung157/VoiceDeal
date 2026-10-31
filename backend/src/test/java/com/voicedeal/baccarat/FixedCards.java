package com.voicedeal.baccarat;

import java.util.ArrayDeque;
import java.util.Deque;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;

/** 점수만 지정해 정해진 순서로 카드를 내주는 테스트용 공급원. 0은 10으로 만든다. */
final class FixedCards implements CardSource {

	private final Deque<Card> cards = new ArrayDeque<>();

	FixedCards(int... points) {
		for (int p : points) {
			cards.add(card(p));
		}
	}

	static Card card(int points) {
		Rank rank = switch (points) {
			case 0 -> Rank.TEN;
			case 1 -> Rank.ACE;
			case 2 -> Rank.TWO;
			case 3 -> Rank.THREE;
			case 4 -> Rank.FOUR;
			case 5 -> Rank.FIVE;
			case 6 -> Rank.SIX;
			case 7 -> Rank.SEVEN;
			case 8 -> Rank.EIGHT;
			case 9 -> Rank.NINE;
			default -> throw new IllegalArgumentException("points: " + points);
		};
		return new Card(Suit.SPADES, rank);
	}

	@Override
	public Card draw() {
		Card card = cards.poll();
		if (card == null) {
			throw new IllegalStateException("no more fixed cards");
		}
		return card;
	}

	int remaining() {
		return cards.size();
	}
}
