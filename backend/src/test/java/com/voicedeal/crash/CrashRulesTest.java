package com.voicedeal.crash;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;

class CrashRulesTest {

	@Test
	void crashPointFollowsZeroPointNineSevenOverXAndIsCappedAtOneHundred() {
		assertThat(CrashRules.crashPoint(0.0)).isEqualByComparingTo("1.00");
		assertThat(CrashRules.crashPoint(0.515)).isEqualByComparingTo("2.00");
		assertThat(CrashRules.crashPoint(0.9999)).isEqualByComparingTo("100.00");
		SplittableRandom random = new SplittableRandom(7);
		int n = 200_000;
		int atLeastTwo = 0;
		int atLeastTen = 0;
		for (int i = 0; i < n; i++) {
			BigDecimal point = CrashRules.crashPoint(random);
			assertThat(point.scale()).isEqualTo(2);
			if (point.compareTo(new BigDecimal("2")) >= 0) {
				atLeastTwo++;
			}
			if (point.compareTo(BigDecimal.TEN) >= 0) {
				atLeastTen++;
			}
		}
		assertThat(atLeastTwo / (double) n).isBetween(0.48, 0.49);
		assertThat(atLeastTen / (double) n).isBetween(0.093, 0.101);
	}

	@Test
	void multiplierGrowsExponentiallyAndPayoutUsesIt() {
		assertThat(CrashRules.multiplierAt(0)).isEqualByComparingTo("1.00");
		assertThat(CrashRules.multiplierAt(7)).isEqualByComparingTo("2.01");
		assertThat(CrashRules.multiplierAt(60)).isEqualByComparingTo("100.00");
		assertThat(CrashRules.payout(1_000, new BigDecimal("2.37"))).isEqualTo(2_370);
		assertThat(CrashRules.autoWins(new BigDecimal("2.00"), new BigDecimal("2.00"))).isFalse();
		assertThat(CrashRules.autoWins(new BigDecimal("100.00"), new BigDecimal("100.00"))).isTrue();
		assertThat(CrashRules.validAuto(new BigDecimal("1.01"))).isTrue();
		assertThat(CrashRules.validAuto(new BigDecimal("1.00"))).isFalse();
		assertThat(CrashRules.validAuto(new BigDecimal("2.505"))).isFalse();
		assertThat(CrashRules.validAuto(null)).isTrue();
	}
}
