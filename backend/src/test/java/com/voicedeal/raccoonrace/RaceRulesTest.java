package com.voicedeal.raccoonrace;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;

class RaceRulesTest {

	@Test
	void winnerFinishesFirstAndSplitsIncreaseToTheFinish() {
		SplittableRandom random = new SplittableRandom(11);
		int[] wins = new int[RaceRules.LANES];
		int n = 30_000;
		for (int i = 0; i < n; i++) {
			RaceRules.Race race = RaceRules.draw(random);
			wins[race.winner() - 1]++;
			assertThat(race.splits()).hasSize(RaceRules.LANES);
			int winnerFinish = race.finishMs(race.winner());
			assertThat(winnerFinish).isBetween(6500, 7500);
			for (int lane = 1; lane <= RaceRules.LANES; lane++) {
				List<Integer> s = race.splits().get(lane - 1);
				assertThat(s).hasSize(RaceRules.SEGMENTS);
				for (int k = 1; k < s.size(); k++) {
					assertThat(s.get(k)).isGreaterThan(s.get(k - 1));
				}
				if (lane != race.winner()) {
					assertThat(race.finishMs(lane)).isBetween(winnerFinish + 150, winnerFinish + 1200);
				}
			}
			assertThat(race.durationMs()).isLessThanOrEqualTo(7500 + 1200 + RaceRules.AFTER_FINISH_MS);
		}
		// 세 마리가 고르게 이긴다(각 1/3 ± 2%p).
		for (int w : wins) {
			assertThat(w / (double) n).isBetween(0.313, 0.353);
		}
	}

	@Test
	void payoutIsTwoPointNineTimesAndSplitsRoundTripThroughJson() {
		assertThat(RaceRules.payout(100)).isEqualTo(290);
		assertThat(RaceRules.payout(1_000)).isEqualTo(2_900);
		RaceRules.Race race = new RaceRules.Race(2, List.of(List.of(1, 2, 3), List.of(4, 5, 6), List.of(7, 8, 9)));
		assertThat(RaceRules.splitsJson(race)).isEqualTo("[[1,2,3],[4,5,6],[7,8,9]]");
		assertThat(RaceRepository.parseSplits("[[1, 2, 3], [4, 5, 6], [7, 8, 9]]")).isEqualTo(race.splits());
		assertThat(RaceRules.lane(RaceRules.target(3))).isEqualTo(3);
	}
}
