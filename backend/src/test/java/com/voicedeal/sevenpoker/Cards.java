package com.voicedeal.sevenpoker;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;

/** "As 10h 9c"처럼 숫자+무늬(s♠ d◆ h♥ c♣)로 적은 카드를 그 순서대로 내주는 테스트용 공급원. */
final class Cards implements CardSource {

	private final Deque<Card> cards;

	Cards(String text) {
		cards = new ArrayDeque<>(list(text));
	}

	static List<Card> list(String text) {
		List<Card> parsed = new ArrayList<>();
		for (String token : text.trim().split("\\s+")) {
			parsed.add(card(token));
		}
		return parsed;
	}

	static Card card(String token) {
		String rank = token.substring(0, token.length() - 1);
		Suit suit = switch (token.charAt(token.length() - 1)) {
			case 's' -> Suit.SPADES;
			case 'd' -> Suit.DIAMONDS;
			case 'h' -> Suit.HEARTS;
			case 'c' -> Suit.CLUBS;
			default -> throw new IllegalArgumentException("suit: " + token);
		};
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
			default -> throw new IllegalArgumentException("rank: " + token);
		};
		return new Card(suit, parsed);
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
