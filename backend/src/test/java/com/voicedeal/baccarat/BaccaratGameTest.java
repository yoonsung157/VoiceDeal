package com.voicedeal.baccarat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.ShuffledShoe;
import com.voicedeal.card.Suit;

class BaccaratGameTest {

	// 배분 순서: 플레이어1, 뱅커1, 플레이어2, 뱅커2, (플레이어3), (뱅커3)

	@Test
	void scoreUsesLastDigitAndFaceCardsCountZero() {
		assertThat(BaccaratGame.score(List.of(new Card(Suit.HEARTS, Rank.SEVEN), new Card(Suit.CLUBS, Rank.EIGHT))))
				.isEqualTo(5);
		assertThat(BaccaratGame.score(List.of(new Card(Suit.HEARTS, Rank.KING), new Card(Suit.CLUBS, Rank.QUEEN),
				new Card(Suit.SPADES, Rank.JACK)))).isZero();
		assertThat(BaccaratGame.score(List.of(new Card(Suit.HEARTS, Rank.ACE), new Card(Suit.CLUBS, Rank.NINE))))
				.isZero();
	}

	@Test
	void playerNaturalEndsRoundWithoutDrawing() {
		FixedCards cards = new FixedCards(4, 3, 4, 4, 9, 9);
		BaccaratResult result = BaccaratGame.play(cards);

		assertThat(result.playerCards()).hasSize(2);
		assertThat(result.bankerCards()).hasSize(2);
		assertThat(result.playerScore()).isEqualTo(8);
		assertThat(result.bankerScore()).isEqualTo(7);
		assertThat(result.winner()).isEqualTo(BaccaratSide.PLAYER);
		assertThat(cards.remaining()).isEqualTo(2);
	}

	@Test
	void bankerNaturalStopsPlayerFromDrawing() {
		BaccaratResult result = BaccaratGame.play(new FixedCards(1, 9, 2, 0, 5, 5));

		assertThat(result.playerCards()).hasSize(2);
		assertThat(result.bankerCards()).hasSize(2);
		assertThat(result.winner()).isEqualTo(BaccaratSide.BANKER);
	}

	@Test
	void naturalNinesTie() {
		BaccaratResult result = BaccaratGame.play(new FixedCards(9, 4, 0, 5));

		assertThat(result.playerScore()).isEqualTo(9);
		assertThat(result.bankerScore()).isEqualTo(9);
		assertThat(result.winner()).isEqualTo(BaccaratSide.TIE);
	}

	@ParameterizedTest(name = "player {0} stands")
	@CsvSource({ "6", "7" })
	void playerStandsOnSixOrSeven(int playerTotal) {
		// 뱅커 6: 플레이어가 스탠드하면 뱅커도 스탠드한다.
		BaccaratResult result = BaccaratGame.play(new FixedCards(playerTotal, 6, 0, 0, 9));

		assertThat(result.playerCards()).hasSize(2);
		assertThat(result.bankerCards()).hasSize(2);
	}

	@Test
	void bankerDrawsOnFiveWhenPlayerStands() {
		BaccaratResult result = BaccaratGame.play(new FixedCards(6, 5, 0, 0, 3));

		assertThat(result.playerCards()).hasSize(2);
		assertThat(result.bankerCards()).hasSize(3);
		assertThat(result.bankerScore()).isEqualTo(8);
		assertThat(result.winner()).isEqualTo(BaccaratSide.BANKER);
	}

	@Test
	void playerDrawsOnFive() {
		BaccaratResult result = BaccaratGame.play(new FixedCards(5, 7, 0, 0, 2));

		assertThat(result.playerCards()).hasSize(3);
		assertThat(result.playerScore()).isEqualTo(7);
		assertThat(result.bankerCards()).hasSize(2);
		assertThat(result.winner()).isEqualTo(BaccaratSide.TIE);
	}

	/**
	 * 플레이어가 세 번째 카드를 받은 뒤 뱅커의 추가 카드 표 전체.
	 * 열: 플레이어 세 번째 카드 점수 0~9, D=받음, S=스탠드.
	 */
	@ParameterizedTest(name = "banker {0}: {1}")
	@CsvSource({
			"0, DDDDDDDDDD",
			"1, DDDDDDDDDD",
			"2, DDDDDDDDDD",
			"3, DDDDDDDDSD",
			"4, SSDDDDDDSS",
			"5, SSSSDDDDSS",
			"6, SSSSSSDDSS",
			"7, SSSSSSSSSS" })
	void bankerThirdCardTable(int bankerTotal, String row) {
		for (int third = 0; third <= 9; third++) {
			boolean expectedDraw = row.charAt(third) == 'D';
			// 플레이어 0+0으로 반드시 받게 하고, 뱅커는 bankerTotal+0으로 맞춘다.
			BaccaratResult result = BaccaratGame.play(new FixedCards(0, bankerTotal, 0, 0, third, 0));

			assertThat(result.playerCards()).as("player third %d", third).hasSize(3);
			assertThat(result.bankerCards()).as("banker %d, player third %d", bankerTotal, third)
					.hasSize(expectedDraw ? 3 : 2);
		}
	}

	@Test
	void playsFullRoundFromRealShoe() {
		BaccaratResult result = BaccaratGame.play(ShuffledShoe.newShoe(BaccaratGame.DECKS));

		assertThat(result.playerCards()).hasSizeBetween(2, 3);
		assertThat(result.bankerCards()).hasSizeBetween(2, 3);
		assertThat(result.playerScore()).isBetween(0, 9);
		assertThat(result.bankerScore()).isBetween(0, 9);
	}
}
