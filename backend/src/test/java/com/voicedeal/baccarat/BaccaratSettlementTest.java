package com.voicedeal.baccarat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class BaccaratSettlementTest {

	@ParameterizedTest(name = "{0} {1} on {2} -> {3} {4}")
	@CsvSource({
			"PLAYER, 100,    PLAYER, WIN,  200",
			"PLAYER, 10000,  PLAYER, WIN,  20000",
			"BANKER, 100,    BANKER, WIN,  195",
			"BANKER, 300,    BANKER, WIN,  585",
			"BANKER, 10000,  BANKER, WIN,  19500",
			"TIE,    100,    TIE,    WIN,  900",
			"TIE,    10000,  TIE,    WIN,  90000",
			"PLAYER, 500,    TIE,    PUSH, 500",
			"BANKER, 500,    TIE,    PUSH, 500",
			"PLAYER, 500,    BANKER, LOSE, 0",
			"BANKER, 500,    PLAYER, LOSE, 0",
			"TIE,    500,    PLAYER, LOSE, 0",
			"TIE,    500,    BANKER, LOSE, 0" })
	void settles(BaccaratSide target, long stake, BaccaratSide winner, BetOutcome outcome, long payout) {
		assertThat(BaccaratSettlement.settle(target, stake, winner)).isEqualTo(new Settlement(outcome, payout));
	}

	@Test
	void bankerWinFromDocumentedExample() {
		// 잔액 1,000칩에서 뱅커 100칩 베팅 후 승리하면 최종 1,095칩.
		long balance = 1_000 - 100;
		balance += BaccaratSettlement.settle(BaccaratSide.BANKER, 100, BaccaratSide.BANKER).payoutAmount();

		assertThat(balance).isEqualTo(1_095);
	}

	@ParameterizedTest
	@ValueSource(longs = { 0, -100, 99, 150, 10_001, 10_100, Long.MAX_VALUE })
	void rejectsInvalidStake(long stake) {
		assertThatThrownBy(() -> BaccaratSettlement.settle(BaccaratSide.PLAYER, stake, BaccaratSide.PLAYER))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
