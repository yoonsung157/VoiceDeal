package com.voicedeal.blackjack;

import java.util.ArrayDeque;
import java.util.Deque;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;

/** "A 10 K 5"처럼 적은 순서대로 카드를 내주는 테스트용 공급원. */
final class Deck implements CardSource {

	private final Deque<Card> cards = new ArrayDeque<>();

	Deck(String ranks) {
		for (String rank : ranks.trim().split("\\s+")) {
			cards.add(card(rank));
		}
	}

	static Card card(String rank) {
		Rank parsed = switch (rank) {
			case "A" -> Rank.ACE;
			case "2" -> Rank.TWO;
			case "3" -> Rank.THREE;
			case "4" -> Rank.FOUR;
			case "5" -> Rank.FIVE;
			case "6" -> Rank.SIX;
			case "7" -> Rank.SEVEN;
			case "8" -> Rank.EIGHT;
			case "9" -> Rank.NINE;
			case "10" -> Rank.TEN;
			case "J" -> Rank.JACK;
			case "Q" -> Rank.QUEEN;
			case "K" -> Rank.KING;
			default -> throw new IllegalArgumentException("rank: " + rank);
		};
		return new Card(Suit.SPADES, parsed);
	}

	@Override
	public Card draw() {
		Card card = cards.poll();
		if (card == null) {
			throw new IllegalStateException("no more cards");
		}
		return card;
	}

	int remaining() {
		return cards.size();
	}
}
