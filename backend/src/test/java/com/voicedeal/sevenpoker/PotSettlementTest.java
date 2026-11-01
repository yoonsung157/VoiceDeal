package com.voicedeal.sevenpoker;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.voicedeal.sevenpoker.PotSettlement.Pot;

class PotSettlementTest {

	private static final PokerHand BEST = PokerHand.evaluate(Cards.list("As Ad Ah 2c 3c"));
	private static final PokerHand MIDDLE = PokerHand.evaluate(Cards.list("Ks Kd 2h 3c 5c"));
	private static final PokerHand WORST = PokerHand.evaluate(Cards.list("Qs 9d 2h 3c 5d"));

	private static void assertConserved(long[] contributed, PotSettlement settlement) {
		assertThat(settlement.totalPayout() + settlement.fee()).isEqualTo(Arrays.stream(contributed).sum());
	}

	@Test
	void winnerTakesPotMinusFivePercent() {
		long[] contributed = { 1_500, 1_500 };
		PotSettlement settlement = PotSettlement.settle(contributed, new PokerHand[] { WORST, BEST });

		assertThat(settlement.pots()).containsExactly(new Pot(3_000, 150, 1, List.of(0, 1)));
		assertThat(settlement.payouts()).containsExactly(0L, 2_850L);
		assertThat(settlement.fee()).isEqualTo(150);
		assertConserved(contributed, settlement);
	}

	@Test
	void uncalledBetIsReturnedBeforeFee() {
		// 0번이 100을 더 걸었고 1번이 다이했다
		long[] contributed = { 200, 100 };
		PotSettlement settlement = PotSettlement.settle(contributed, new PokerHand[] { WORST, null });

		assertThat(settlement.returned()).containsExactly(100L, 0L);
		assertThat(settlement.pots()).containsExactly(new Pot(200, 10, 0, List.of(0)));
		assertThat(settlement.payouts()).containsExactly(290L, 0L);
		assertConserved(contributed, settlement);
	}

	@Test
	void allInSplitsMainAndSidePots() {
		// 0번은 300 올인, 1·2번은 1,000씩 냈다
		long[] contributed = { 300, 1_000, 1_000 };
		PotSettlement settlement = PotSettlement.settle(contributed, new PokerHand[] { BEST, MIDDLE, WORST });

		assertThat(settlement.pots()).containsExactly(
				new Pot(900, 45, 0, List.of(0, 1, 2)),
				new Pot(1_400, 70, 1, List.of(1, 2)));
		assertThat(settlement.payouts()).containsExactly(855L, 1_330L, 0L);
		assertConserved(contributed, settlement);
	}

	@Test
	void shortAllInWinsOnlyMainPotAndBiggerStackGetsExcessBack() {
		// 0번 300 올인(최고 패), 1번 1,000, 2번은 600 내고 다이
		long[] contributed = { 300, 1_000, 600 };
		PotSettlement settlement = PotSettlement.settle(contributed, new PokerHand[] { BEST, MIDDLE, null });

		assertThat(settlement.returned()).containsExactly(0L, 400L, 0L);
		assertThat(settlement.pots()).containsExactly(
				new Pot(900, 45, 0, List.of(0, 1)),
				new Pot(600, 30, 1, List.of(1)));
		assertThat(settlement.payouts()).containsExactly(855L, 970L, 0L);
		assertConserved(contributed, settlement);
	}

	@Test
	void foldedChipsStayInPotsTheyReached() {
		// 0번 500 내고 다이, 1번 300 올인, 2번 1,000(500은 아무도 받지 않음)
		long[] contributed = { 500, 300, 1_000 };
		PotSettlement settlement = PotSettlement.settle(contributed, new PokerHand[] { null, WORST, BEST });

		assertThat(settlement.returned()).containsExactly(0L, 0L, 500L);
		assertThat(settlement.pots()).containsExactly(
				new Pot(900, 45, 2, List.of(1, 2)),
				new Pot(400, 20, 2, List.of(2)));
		assertConserved(contributed, settlement);
	}

	@Test
	void oddAllInAmountsRoundFeeDown() {
		long[] contributed = { 1_150, 1_150 };
		PotSettlement settlement = PotSettlement.settle(contributed, new PokerHand[] { BEST, WORST });

		assertThat(settlement.pots().get(0).fee()).isEqualTo(115);
		assertThat(PotSettlement.settle(new long[] { 1_155, 1_155 }, new PokerHand[] { BEST, WORST })
				.pots().get(0).fee()).isEqualTo(115);
		assertConserved(contributed, settlement);
	}
}
