package com.voicedeal.sicbo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.voicedeal.sicbo.SicBoGame.Bet;
import com.voicedeal.sicbo.SicBoGame.Outcome;

class SicBoGameTest {

	/** 216가지 결과 전체에서 자리별 원금 포함 지급 배수의 합(= 환수율 × 216). 마카오 표준표에서 계산한 값이다. */
	private static final Map<String, Integer> RETURN_PER_216 = Map.ofEntries(
			Map.entry("SMALL", 210), Map.entry("BIG", 210), Map.entry("ODD", 210), Map.entry("EVEN", 210),
			Map.entry("ANY_TRIPLE", 186),
			Map.entry("TOTAL_4", 183), Map.entry("TOTAL_5", 186), Map.entry("TOTAL_6", 180), Map.entry("TOTAL_7", 195),
			Map.entry("TOTAL_8", 189), Map.entry("TOTAL_9", 175), Map.entry("TOTAL_10", 189),
			Map.entry("TOTAL_11", 189), Map.entry("TOTAL_12", 175), Map.entry("TOTAL_13", 189),
			Map.entry("TOTAL_14", 195), Map.entry("TOTAL_15", 180), Map.entry("TOTAL_16", 186),
			Map.entry("TOTAL_17", 183));

	@Test
	void hasFiftyTwoSpotsThatFitTheBetTargetColumn() {
		assertThat(SicBoSpot.values()).hasSize(52);
		for (SicBoSpot spot : SicBoSpot.values()) {
			assertThat(spot.target()).startsWith("SIC_BO_").hasSizeLessThanOrEqualTo(20);
		}
	}

	@Test
	void everySpotReturnsExactlyTheStandardTableOverAll216Rolls() {
		for (SicBoSpot spot : SicBoSpot.values()) {
			int sum = 0;
			for (int[] dice : allRolls()) {
				sum += spot.returnMultiple(dice);
			}
			int expected = RETURN_PER_216.containsKey(spot.name()) ? RETURN_PER_216.get(spot.name())
					: switch (spot.name().substring(0, 4)) {
						case "SING" -> 199;
						case "DOUB" -> 176;
						case "TRIP" -> 181;
						case "PAIR" -> 180;
						default -> throw new AssertionError(spot);
					};
			assertThat(sum).as(spot.name()).isEqualTo(expected);
		}
	}

	@Test
	void tripleLosesSmallBigOddEvenButPaysTripleBets() {
		SicBoGame.Roll roll = SicBoGame.roll(new int[] { 4, 4, 4 }, List.of(new Bet(SicBoSpot.BIG, 100),
				new Bet(SicBoSpot.EVEN, 100), new Bet(SicBoSpot.ANY_TRIPLE, 100), new Bet(SicBoSpot.TRIPLE_4, 100),
				new Bet(SicBoSpot.DOUBLE_4, 100), new Bet(SicBoSpot.SINGLE_4, 100), new Bet(SicBoSpot.TOTAL_12, 100)));

		assertThat(roll.total()).isEqualTo(12);
		assertThat(roll.triple()).isTrue();
		assertThat(roll.bets()).extracting(SicBoGame.BetResult::spot, SicBoGame.BetResult::outcome,
				SicBoGame.BetResult::payout).containsExactly(
						tuple(SicBoSpot.BIG, Outcome.LOSE, 0L),
						tuple(SicBoSpot.EVEN, Outcome.LOSE, 0L),
						tuple(SicBoSpot.ANY_TRIPLE, Outcome.WIN, 3_100L),
						tuple(SicBoSpot.TRIPLE_4, Outcome.WIN, 18_100L),
						tuple(SicBoSpot.DOUBLE_4, Outcome.WIN, 1_100L),
						tuple(SicBoSpot.SINGLE_4, Outcome.WIN, 400L),
						tuple(SicBoSpot.TOTAL_12, Outcome.WIN, 700L));
		assertThat(roll.totalStake()).isEqualTo(700);
		assertThat(roll.totalPayout()).isEqualTo(23_400);
	}

	@Test
	void mixedRollPaysEachSpotSeparately() {
		SicBoGame.Roll roll = SicBoGame.roll(new int[] { 2, 5, 2 }, List.of(new Bet(SicBoSpot.SMALL, 1_000),
				new Bet(SicBoSpot.ODD, 500), new Bet(SicBoSpot.PAIR_25, 200), new Bet(SicBoSpot.SINGLE_2, 300),
				new Bet(SicBoSpot.DOUBLE_5, 100), new Bet(SicBoSpot.TOTAL_9, 100)));

		assertThat(roll.dice()).containsExactly(2, 5, 2);
		assertThat(roll.total()).isEqualTo(9);
		assertThat(roll.triple()).isFalse();
		assertThat(roll.bets()).extracting(SicBoGame.BetResult::payout)
				.containsExactly(2_000L, 1_000L, 1_200L, 900L, 0L, 700L);
		assertThat(roll.totalStake()).isEqualTo(2_200);
		assertThat(roll.totalPayout()).isEqualTo(5_800);
	}

	@Test
	void rejectsBadBets() {
		assertThatThrownBy(() -> SicBoGame.validateBets(List.of())).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SicBoGame.validateBets(List.of(new Bet(SicBoSpot.BIG, 150))))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SicBoGame.validateBets(List.of(new Bet(SicBoSpot.BIG, 0))))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SicBoGame.validateBets(
				List.of(new Bet(SicBoSpot.BIG, 100), new Bet(SicBoSpot.BIG, 100))))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SicBoGame.validateBets(
				List.of(new Bet(SicBoSpot.BIG, 5_000), new Bet(SicBoSpot.SMALL, 5_100))))
				.isInstanceOf(IllegalArgumentException.class);
		assertThat(SicBoGame.validateBets(List.of(new Bet(SicBoSpot.BIG, 5_000), new Bet(SicBoSpot.SMALL, 5_000))))
				.isEqualTo(10_000);
	}

	@Test
	void rejectsImpossibleDice() {
		List<Bet> bets = List.of(new Bet(SicBoSpot.BIG, 100));
		assertThatThrownBy(() -> SicBoGame.roll(new int[] { 0, 1, 1 }, bets))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SicBoGame.roll(new int[] { 1, 1 }, bets)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void diceStayInRange() {
		SicBoDice dice = new SicBoDice();
		for (int i = 0; i < 1_000; i++) {
			for (int die : dice.next()) {
				assertThat(die).isBetween(1, 6);
			}
		}
	}

	private static List<int[]> allRolls() {
		List<int[]> rolls = new ArrayList<>();
		for (int a = 1; a <= 6; a++) {
			for (int b = 1; b <= 6; b++) {
				for (int c = 1; c <= 6; c++) {
					rolls.add(new int[] { a, b, c });
				}
			}
		}
		return rolls;
	}
}
