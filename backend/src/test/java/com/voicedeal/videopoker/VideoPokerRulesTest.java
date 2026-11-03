package com.voicedeal.videopoker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;

class VideoPokerRulesTest {

	/** "AS KS QS JS 10S"처럼 랭크+무늬(S·H·D·C)로 적는다. */
	static List<Card> cards(String text) {
		return Arrays.stream(text.trim().split("\\s+")).map(VideoPokerRulesTest::card).toList();
	}

	static Card card(String text) {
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
			case "J" -> Rank.JACK;
			case "Q" -> Rank.QUEEN;
			case "K" -> Rank.KING;
			default -> Rank.values()[Integer.parseInt(rank) - 1];
		};
		return new Card(suit, parsed);
	}

	@ParameterizedTest
	@CsvSource({
			"AS KS QS JS 10S, ROYAL_FLUSH",
			"10H JH QH KH AH, ROYAL_FLUSH",
			"9D 10D JD QD KD, STRAIGHT_FLUSH",
			"AC 2C 3C 4C 5C, STRAIGHT_FLUSH",
			"7S 7H 7D 7C 2S, FOUR_OF_A_KIND",
			"3S 3H 3D KC KS, FULL_HOUSE",
			"2H 9H JH 4H KH, FLUSH",
			"5S 6H 7D 8C 9S, STRAIGHT",
			"AS 2H 3D 4C 5S, STRAIGHT",
			"10S JH QD KC AS, STRAIGHT",
			"QS KH AD 2C 3S, NOTHING",
			"8S 8H 8D KC 2S, THREE_OF_A_KIND",
			"4S 4H 9D 9C AS, TWO_PAIR",
			"JS JH 2D 5C 9S, JACKS_OR_BETTER",
			"AS AH 2D 5C 9S, JACKS_OR_BETTER",
			"10S 10H 2D 5C 9S, NOTHING",
			"2S 7H 9D JC KS, NOTHING",
	})
	void evaluatesJacksOrBetterHands(String hand, VideoPokerHand expected) {
		assertThat(VideoPokerRules.evaluate(cards(hand))).isEqualTo(expected);
	}

	@Test
	void paysEightFivePaytableIncludingStake() {
		assertThat(VideoPokerRules.payout(VideoPokerHand.ROYAL_FLUSH, 10_000)).isEqualTo(2_500_000);
		assertThat(VideoPokerRules.payout(VideoPokerHand.FULL_HOUSE, 100)).isEqualTo(800);
		assertThat(VideoPokerRules.payout(VideoPokerHand.FLUSH, 100)).isEqualTo(500);
		assertThat(VideoPokerRules.payout(VideoPokerHand.JACKS_OR_BETTER, 300)).isEqualTo(300);
		assertThat(VideoPokerRules.payout(VideoPokerHand.NOTHING, 300)).isZero();
		assertThat(VideoPokerService.outcome(VideoPokerHand.TWO_PAIR)).isEqualTo("WIN");
		assertThat(VideoPokerService.outcome(VideoPokerHand.JACKS_OR_BETTER)).isEqualTo("PUSH");
		assertThat(VideoPokerService.outcome(VideoPokerHand.NOTHING)).isEqualTo("LOSE");
	}

	@Test
	void rejectsBadStakesAndHandSizes() {
		for (long stake : new long[] { 0, 50, 150, 10_150 }) {
			assertThatThrownBy(() -> VideoPokerRules.validateStake(stake)).isInstanceOf(IllegalArgumentException.class);
		}
		VideoPokerRules.validateStake(100);
		VideoPokerRules.validateStake(10_000);
		// 최대 베팅은 없다(잔액까지).
		VideoPokerRules.validateStake(1_000_000);
		assertThatThrownBy(() -> VideoPokerRules.evaluate(cards("AS KS QS JS")))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
