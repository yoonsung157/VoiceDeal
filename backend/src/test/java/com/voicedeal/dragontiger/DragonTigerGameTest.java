package com.voicedeal.dragontiger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;
import com.voicedeal.dragontiger.DragonTigerGame.Bet;
import com.voicedeal.dragontiger.DragonTigerGame.Outcome;
import com.voicedeal.dragontiger.DragonTigerGame.Winner;

class DragonTigerGameTest {

	private static Card card(Rank rank, Suit suit) {
		return new Card(suit, rank);
	}

	@Test
	void aceIsLowestAndKingIsHighest() {
		assertThat(DragonTigerGame.rank(card(Rank.ACE, Suit.SPADES))).isEqualTo(1);
		assertThat(DragonTigerGame.rank(card(Rank.TEN, Suit.SPADES))).isEqualTo(10);
		assertThat(DragonTigerGame.rank(card(Rank.JACK, Suit.SPADES))).isEqualTo(11);
		assertThat(DragonTigerGame.rank(card(Rank.KING, Suit.SPADES))).isEqualTo(13);
		var round = DragonTigerGame.play(card(Rank.KING, Suit.CLUBS), card(Rank.QUEEN, Suit.CLUBS),
				List.of(new Bet(DragonTigerSpot.DRAGON, 100)));
		assertThat(round.winner()).isEqualTo(Winner.DRAGON);
	}

	@Test
	void higherCardWinsEvenMoney() {
		var round = DragonTigerGame.play(card(Rank.THREE, Suit.HEARTS), card(Rank.NINE, Suit.SPADES),
				List.of(new Bet(DragonTigerSpot.DRAGON, 1_000), new Bet(DragonTigerSpot.TIGER, 500),
						new Bet(DragonTigerSpot.TIE, 100)));

		assertThat(round.winner()).isEqualTo(Winner.TIGER);
		assertThat(round.suitedTie()).isFalse();
		assertThat(round.bets()).extracting("spot", "outcome", "payout").containsExactly(
				tuple(DragonTigerSpot.DRAGON, Outcome.LOSE, 0L), tuple(DragonTigerSpot.TIGER, Outcome.WIN, 1_000L),
				tuple(DragonTigerSpot.TIE, Outcome.LOSE, 0L));
		assertThat(round.totalStake()).isEqualTo(1_600);
		assertThat(round.totalPayout()).isEqualTo(1_000);
	}

	@Test
	void tieReturnsHalfOfDragonAndTigerAndPaysTie() {
		var round = DragonTigerGame.play(card(Rank.SEVEN, Suit.HEARTS), card(Rank.SEVEN, Suit.CLUBS),
				List.of(new Bet(DragonTigerSpot.DRAGON, 1_000), new Bet(DragonTigerSpot.TIGER, 100),
						new Bet(DragonTigerSpot.TIE, 200), new Bet(DragonTigerSpot.SUITED_TIE, 100)));

		assertThat(round.winner()).isEqualTo(Winner.TIE);
		assertThat(round.suitedTie()).isFalse();
		assertThat(round.bets()).extracting("outcome", "payout").containsExactly(tuple(Outcome.HALF, 500L),
				tuple(Outcome.HALF, 50L), tuple(Outcome.WIN, 1_800L), tuple(Outcome.LOSE, 0L));
	}

	@Test
	void suitedTiePaysFiftyToOneAndTieToo() {
		var round = DragonTigerGame.play(card(Rank.QUEEN, Suit.DIAMONDS), card(Rank.QUEEN, Suit.DIAMONDS),
				List.of(new Bet(DragonTigerSpot.TIE, 100), new Bet(DragonTigerSpot.SUITED_TIE, 100)));

		assertThat(round.suitedTie()).isTrue();
		assertThat(round.bets()).extracting("payout").containsExactly(900L, 5_100L);
	}

	/**
	 * 8덱(416장)에서 드래곤·타이거 두 장을 뽑는 모든 경우의 수로 자리별 환수율을 센다. 절반 반환이 있어 2칩 기준 지급액을 더한다.
	 * 카드 한 장마다 타이거는 415장: 같은 서열 31장(그중 같은 카드 7장), 드래곤보다 낮은 서열 (r−1)×32장.
	 */
	@Test
	void returnToPlayerMatchesTheStandardOddsOverEveryDeal() {
		List<Card> deck = new ArrayList<>();
		for (Suit suit : Suit.values()) {
			for (Rank rank : Rank.values()) {
				deck.add(card(rank, suit));
			}
		}
		Map<DragonTigerSpot, Long> sums = new java.util.EnumMap<>(DragonTigerSpot.class);
		for (Card dragon : deck) {
			for (Card tiger : deck) {
				long ways = dragon.equals(tiger) ? 8 * 7 : 8 * 8;
				for (DragonTigerSpot spot : DragonTigerSpot.values()) {
					long payout = DragonTigerGame.play(dragon, tiger, List.of(new Bet(spot, 200))).totalPayout() / 100;
					sums.merge(spot, payout * ways, Long::sum);
				}
			}
		}
		long deals = 416L * 415;
		// 드래곤: (4×192 + 1×31) / (2×415) = 799/830 ≈ 96.27%
		assertThat(sums.get(DragonTigerSpot.DRAGON)).isEqualTo(416L * 799);
		assertThat(sums.get(DragonTigerSpot.TIGER)).isEqualTo(416L * 799);
		// 타이: 9 × 31/415 ≈ 67.2%, 같은 무늬 타이: 51 × 7/415 ≈ 86.0% (2칩 기준이라 ×2)
		assertThat(sums.get(DragonTigerSpot.TIE)).isEqualTo(416L * 31 * 18);
		assertThat(sums.get(DragonTigerSpot.SUITED_TIE)).isEqualTo(416L * 7 * 102);
		assertThat((double) sums.get(DragonTigerSpot.DRAGON) / (2 * deals)).isBetween(0.9626, 0.9627);
	}

	@Test
	void rejectsBadBets() {
		Card c = card(Rank.TWO, Suit.SPADES);
		for (List<Bet> bad : List.of(List.<Bet>of(), List.of(new Bet(DragonTigerSpot.DRAGON, 150)),
				List.of(new Bet(DragonTigerSpot.DRAGON, 0)),
				List.of(new Bet(DragonTigerSpot.TIE, 100), new Bet(DragonTigerSpot.TIE, 100)))) {
			assertThatThrownBy(() -> DragonTigerGame.play(c, c, bad)).isInstanceOf(IllegalArgumentException.class);
		}
		assertThat(DragonTigerGame.validateBets(List.of(new Bet(DragonTigerSpot.DRAGON, 5_000),
				new Bet(DragonTigerSpot.TIGER, 5_000)))).isEqualTo(10_000);
		// 최대 베팅은 없다(잔액까지). 단위만 맞으면 합계가 10,000칩을 넘어도 받는다.
		assertThat(DragonTigerGame.validateBets(List.of(new Bet(DragonTigerSpot.DRAGON, 250_000),
				new Bet(DragonTigerSpot.TIGER, 100)))).isEqualTo(250_100);
		// 잔액 상한(1조)을 넘는 금액은 합계가 넘치기 전에 거절한다(2026-11-11 점검 ⑬).
		assertThat(DragonTigerGame.validateBets(List.of(new Bet(DragonTigerSpot.DRAGON, DragonTigerGame.MAX_STAKE))))
				.isEqualTo(DragonTigerGame.MAX_STAKE);
		assertThatThrownBy(() -> DragonTigerGame.validateBets(List.of(new Bet(DragonTigerSpot.DRAGON, 9_000_000_000_000_000_000L),
				new Bet(DragonTigerSpot.TIGER, 9_000_000_000_000_000_000L)))).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void targetsFitTheBetTargetColumn() {
		for (DragonTigerSpot spot : DragonTigerSpot.values()) {
			assertThat(spot.target()).startsWith("DT_").hasSizeLessThanOrEqualTo(20);
		}
	}
}
