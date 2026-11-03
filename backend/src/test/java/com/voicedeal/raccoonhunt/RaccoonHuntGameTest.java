package com.voicedeal.raccoonhunt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class RaccoonHuntGameTest {

	@Test
	void winPaysTwoPointNineTimesIncludingStake() {
		var round = RaccoonHuntGame.play(2, 1_000, 1, 2);

		assertThat(round.outcome()).isEqualTo(RaccoonHuntGame.Outcome.WIN);
		assertThat(round.payout()).isEqualTo(2_900);
		assertThat(RaccoonHuntGame.play(1, 100, 3, 1).payout()).isEqualTo(290);
		assertThat(RaccoonHuntGame.play(3, 10_000, 3, 3).payout()).isEqualTo(29_000);
	}

	@Test
	void wrongCaveLosesWhateverTheEntryCave() {
		var round = RaccoonHuntGame.play(1, 500, 1, 3);

		assertThat(round.outcome()).isEqualTo(RaccoonHuntGame.Outcome.LOSE);
		assertThat(round.payout()).isZero();
	}

	@Test
	void returnToPlayerIsNinetySixPointSevenPercent() {
		// 나올 동굴 3가지가 같은 확률이므로 동굴마다 100칩씩 건 총지급 / 총베팅이 환수율이다.
		long paid = 0;
		long staked = 0;
		for (int cave = 1; cave <= 3; cave++) {
			for (int exit = 1; exit <= 3; exit++) {
				paid += RaccoonHuntGame.play(cave, 100, 1, exit).payout();
				staked += 100;
			}
		}
		assertThat(paid * 1000 / staked).isEqualTo(966);
		assertThat(paid * 3).isEqualTo(staked * 29 / 10);
	}

	@Test
	void rejectsInvalidCaveAndStake() {
		for (long stake : new long[] { 0, 50, 150, 10_100 }) {
			assertThatThrownBy(() -> RaccoonHuntGame.validate(1, stake)).isInstanceOf(IllegalArgumentException.class);
		}
		for (int cave : new int[] { 0, 4, -1 }) {
			assertThatThrownBy(() -> RaccoonHuntGame.validate(cave, 100)).isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> RaccoonHuntGame.play(1, 100, 0, 1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> RaccoonHuntGame.play(1, 100, 1, 4)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void burrowPicksEveryCaveForEntryAndExit() {
		RaccoonHuntBurrow burrow = new RaccoonHuntBurrow();
		Set<Integer> entries = new HashSet<>();
		Set<Integer> exits = new HashSet<>();
		for (int i = 0; i < 500; i++) {
			int[] caves = burrow.run();
			entries.add(caves[0]);
			exits.add(caves[1]);
		}
		assertThat(entries).containsExactlyInAnyOrder(1, 2, 3);
		assertThat(exits).containsExactlyInAnyOrder(1, 2, 3);
	}
}
