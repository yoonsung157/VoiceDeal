package com.voicedeal.poker;

import java.util.Arrays;
import java.util.List;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;

/** 테스트용 카드 표기: "AS KH 10D 2C"(숫자·문자 + 무늬 S·H·D·C). */
public final class TestCards {

	private TestCards() {
	}

	public static List<Card> cards(String text) {
		return Arrays.stream(text.trim().split("\\s+")).map(TestCards::card).toList();
	}

	public static Card card(String text) {
		String rank = text.substring(0, text.length() - 1);
		Suit suit = switch (text.charAt(text.length() - 1)) {
			case 'S' -> Suit.SPADES;
			case 'H' -> Suit.HEARTS;
			case 'D' -> Suit.DIAMONDS;
			case 'C' -> Suit.CLUBS;
			default -> throw new IllegalArgumentException(text);
		};
		Rank parsed = switch (rank) {
			case "A" -> Rank.ACE;
			case "K" -> Rank.KING;
			case "Q" -> Rank.QUEEN;
			case "J" -> Rank.JACK;
			default -> Rank.values()[Integer.parseInt(rank) - 1];
		};
		return new Card(suit, parsed);
	}
}
