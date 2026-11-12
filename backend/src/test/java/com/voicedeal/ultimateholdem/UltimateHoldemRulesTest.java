package com.voicedeal.ultimateholdem;

import static com.voicedeal.poker.TestCards.cards;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import org.junit.jupiter.api.Test;

import com.voicedeal.poker.StandardHand.Category;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.Outcome;
import com.voicedeal.ultimateholdem.UltimateHoldemRules.Spot;

class UltimateHoldemRulesTest {

	@Test
	void playerFlushBeatsQualifiedDealerAndPaysBlindThreeToTwo() {
		var s = UltimateHoldemRules.settle(cards("AH 9H"), cards("KD KC"), cards("2H 5H JH 3S 8D"), 200, 800, 100, false);
		assertThat(s.player().category()).isEqualTo(Category.FLUSH);
		assertThat(s.dealerQualifies()).isTrue();
		assertThat(s.winner()).isEqualTo(1);
		assertThat(s.bets()).extracting("spot", "outcome", "payout").containsExactly(
				tuple(Spot.ANTE, Outcome.WIN, 400L), tuple(Spot.BLIND, Outcome.WIN, 500L),
				tuple(Spot.PLAY, Outcome.WIN, 1_600L), tuple(Spot.TRIPS, Outcome.WIN, 800L));
		assertThat(s.totalStake()).isEqualTo(1_300);
		assertThat(s.totalPayout()).isEqualTo(3_300);
	}

	@Test
	void dealerNotQualifyingPushesAnteAndSmallWinPushesBlind() {
		var s = UltimateHoldemRules.settle(cards("AH AD"), cards("7C 4D"), cards("2S 9H JC KD 3H"), 100, 300, 0, false);
		assertThat(s.dealerQualifies()).isFalse();
		assertThat(s.bets()).extracting("spot", "outcome", "payout").containsExactly(
				tuple(Spot.ANTE, Outcome.PUSH, 100L), tuple(Spot.BLIND, Outcome.PUSH, 100L), tuple(Spot.PLAY, Outcome.WIN, 600L));
	}

	@Test
	void dealerWinsTakesEverythingButNonQualifiedAntePushes() {
		var qualified = UltimateHoldemRules.settle(cards("5C 4D"), cards("QH QS"), cards("2S 9H JC KD 3H"), 100, 100, 100, false);
		assertThat(qualified.winner()).isEqualTo(-1);
		assertThat(qualified.totalPayout()).isZero();
		// 딜러가 하이카드로 이겨도 자격이 없으면 앤티는 돌려준다.
		var unqualified = UltimateHoldemRules.settle(cards("5C 4D"), cards("AH 10S"), cards("2S 9H JC KD 7H"), 100, 100, 0, false);
		assertThat(unqualified.dealerQualifies()).isFalse();
		assertThat(unqualified.winner()).isEqualTo(-1);
		assertThat(unqualified.bets()).extracting("spot", "payout").containsExactly(tuple(Spot.ANTE, 100L),
				tuple(Spot.BLIND, 0L), tuple(Spot.PLAY, 0L));
	}

	@Test
	void tieReturnsAnteBlindAndPlay() {
		var s = UltimateHoldemRules.settle(cards("2C 3D"), cards("4H 5H"), cards("AS KS QS JS 10S"), 100, 400, 200, false);
		assertThat(s.winner()).isZero();
		// 보드가 로열 플러시라 둘 다 같고, 트립스는 로열 50:1로 따로 받는다.
		assertThat(s.bets()).extracting("spot", "payout").containsExactly(tuple(Spot.ANTE, 100L), tuple(Spot.BLIND, 100L),
				tuple(Spot.PLAY, 400L), tuple(Spot.TRIPS, 10_200L));
	}

	@Test
	void foldLosesAnteAndBlindEvenIfDealerDoesNotQualifyButTripsStillPays() {
		var s = UltimateHoldemRules.settle(cards("8C 8D"), cards("7H 2S"), cards("8S 3H JC KD 4C"), 300, 0, 100, true);
		assertThat(s.winner()).isEqualTo(-1);
		assertThat(s.bets()).extracting("spot", "payout").containsExactly(tuple(Spot.ANTE, 0L), tuple(Spot.BLIND, 0L),
				tuple(Spot.TRIPS, 400L));
	}

	@Test
	void blindTableAndTripsTable() {
		assertThat(UltimateHoldemRules.blindPayout(100, Category.ROYAL_FLUSH)).isEqualTo(50_100);
		assertThat(UltimateHoldemRules.blindPayout(100, Category.STRAIGHT_FLUSH)).isEqualTo(5_100);
		assertThat(UltimateHoldemRules.blindPayout(100, Category.FOUR_OF_A_KIND)).isEqualTo(1_100);
		assertThat(UltimateHoldemRules.blindPayout(100, Category.FULL_HOUSE)).isEqualTo(400);
		assertThat(UltimateHoldemRules.blindPayout(100, Category.FLUSH)).isEqualTo(250);
		assertThat(UltimateHoldemRules.blindPayout(100, Category.STRAIGHT)).isEqualTo(200);
		assertThat(UltimateHoldemRules.blindPayout(100, Category.TWO_PAIR)).isEqualTo(100);
		assertThat(UltimateHoldemRules.tripsPayout(100, Category.THREE_OF_A_KIND)).isEqualTo(400);
		assertThat(UltimateHoldemRules.tripsPayout(100, Category.STRAIGHT)).isEqualTo(500);
		assertThat(UltimateHoldemRules.tripsPayout(100, Category.TWO_PAIR)).isZero();
	}

	@Test
	void stakeLimits() {
		UltimateHoldemRules.validateStakes(1_500, 1_000);
		UltimateHoldemRules.validateStakes(100, 0);
		// 앤티·트립스 최대는 없다(잔액까지).
		UltimateHoldemRules.validateStakes(100_000, 50_000);
		// 잔액 상한(1조)을 넘으면 "앤티×3+트립스" 계산이 넘치기 전에 거절한다(2026-11-11 점검 ⑬).
		for (long[] bad : new long[][] { { 50, 0 }, { 150, 0 }, { 100, 50 }, { 100, 1_150 },
				{ 4_000_000_000_000_000_000L, 0 }, { 100, 9_000_000_000_000_000_000L } }) {
			assertThatThrownBy(() -> UltimateHoldemRules.validateStakes(bad[0], bad[1]))
					.isInstanceOf(IllegalArgumentException.class);
		}
	}
}
