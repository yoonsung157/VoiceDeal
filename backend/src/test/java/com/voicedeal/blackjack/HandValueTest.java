package com.voicedeal.blackjack;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.voicedeal.card.Card;

class HandValueTest {

	private static List<Card> cards(String ranks) {
		return Arrays.stream(ranks.split(" ")).map(Deck::card).toList();
	}

	@ParameterizedTest(name = "{0} -> {1} soft={2}")
	@CsvSource({
			"A 6,      17, true",
			"A 6 10,   17, false",
			"A A,      12, true",
			"A A 9,    21, true",
			"A A A A,  14, true",
			"A 5 5,    21, true",
			"A K,      21, true",
			"K Q,      20, false",
			"J Q 2,    22, false",
			"9 7,      16, false",
			"A 9 K,    20, false" })
	void scoresAcesAsOneOrEleven(String ranks, int total, boolean soft) {
		assertThat(HandValue.of(cards(ranks))).isEqualTo(new HandValue(total, soft));
	}

	@ParameterizedTest(name = "{0} natural={1}")
	@CsvSource({ "A K, true", "Q A, true", "A 10, true", "A 5 5, false", "K Q, false", "7 7 7, false" })
	void naturalIsTwoCardTwentyOne(String ranks, boolean natural) {
		assertThat(HandValue.natural(cards(ranks))).isEqualTo(natural);
	}

	@ParameterizedTest(name = "dealer {0} draws={1}")
	@CsvSource({
			"10 6,   true",
			"A 6,    true",
			"A 5 A,  true",
			"10 7,   false",
			"10 6 A, false",
			"A 7,    false",
			"9 8,    false" })
	void dealerHitsSoftSeventeen(String ranks, boolean draws) {
		assertThat(BlackjackRound.dealerDraws(HandValue.of(cards(ranks)))).isEqualTo(draws);
	}
}
