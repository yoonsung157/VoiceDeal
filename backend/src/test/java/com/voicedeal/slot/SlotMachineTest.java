package com.voicedeal.slot;

import static com.voicedeal.slot.SlotSymbol.BAR;
import static com.voicedeal.slot.SlotSymbol.BELL;
import static com.voicedeal.slot.SlotSymbol.CHERRY;
import static com.voicedeal.slot.SlotSymbol.LEMON;
import static com.voicedeal.slot.SlotSymbol.SEVEN;
import static com.voicedeal.slot.SlotSymbol.WILD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.voicedeal.slot.SlotMachine.LineWin;

class SlotMachineTest {

	// 띠 칸 번호: 8 = 7(위 체리·아래 체리), 18 = 너구리(위 BAR·아래 체리), 25 = 7(위 레몬·아래 체리)

	@Test
	void reelHasAgreedSymbolCounts() {
		Map<SlotSymbol, Long> counts = SlotMachine.REEL.stream()
				.collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));

		assertThat(SlotMachine.REEL).hasSize(32);
		assertThat(counts).containsExactlyInAnyOrderEntriesOf(
				Map.of(WILD, 1L, SEVEN, 2L, BAR, 3L, BELL, 5L, LEMON, 7L, CHERRY, 14L));
	}

	@Test
	void showsStopAndNeighboursTopToBottom() {
		SlotMachine.Spin spin = SlotMachine.spin(new int[] { 0, 18, 31 }, 100);

		assertThat(spin.stops()).containsExactly(0, 18, 31);
		assertThat(spin.reels()).containsExactly(
				List.of(CHERRY, CHERRY, LEMON), // 31(끝에서 처음으로 이어짐), 0, 1
				List.of(BAR, WILD, CHERRY),
				List.of(LEMON, CHERRY, CHERRY)); // 30, 31, 0
	}

	@Test
	void paysEveryWinningLine() {
		// 릴1 체리·7·체리, 릴2 체리·7·체리, 릴3 레몬·7·체리
		SlotMachine.Spin spin = SlotMachine.spin(new int[] { 8, 8, 25 }, 100);

		assertThat(spin.lineWins()).containsExactly(
				new LineWin(PayLine.MIDDLE, SEVEN, 100, 2_000),
				new LineWin(PayLine.BOTTOM, CHERRY, 5, 100));
		assertThat(spin.totalMultiplier()).isEqualTo(105);
		assertThat(spin.payout()).isEqualTo(2_100);
		assertThat(spin.outcome()).isEqualTo(SlotMachine.Outcome.WIN);
	}

	@Test
	void wildSubstitutesOnEveryLineItCrosses() {
		// 가운데 릴의 너구리가 가운데 줄과 두 대각선을 모두 채운다.
		SlotMachine.Spin spin = SlotMachine.spin(new int[] { 8, 18, 8 }, 500);

		assertThat(spin.lineWins()).extracting(LineWin::line, LineWin::symbol).containsExactly(
				tuple(PayLine.MIDDLE, SEVEN),
				tuple(PayLine.BOTTOM, CHERRY),
				tuple(PayLine.DIAGONAL_DOWN, CHERRY),
				tuple(PayLine.DIAGONAL_UP, CHERRY));
		assertThat(spin.totalMultiplier()).isEqualTo(115);
		assertThat(spin.payout()).isEqualTo(115 * 100);
	}

	@Test
	void threeWildsPayWildNotSubstitutedSymbol() {
		SlotMachine.Spin spin = SlotMachine.spin(new int[] { 18, 18, 18 }, 10_000);

		assertThat(spin.lineWins()).containsExactly(
				new LineWin(PayLine.TOP, BAR, 40, 80_000),
				new LineWin(PayLine.MIDDLE, WILD, 200, 400_000),
				new LineWin(PayLine.BOTTOM, CHERRY, 5, 10_000));
		assertThat(spin.payout()).isEqualTo(490_000);
	}

	@Test
	void noMatchingLinePaysNothing() {
		SlotMachine.Spin spin = SlotMachine.spin(new int[] { 0, 4, 10 }, 100);

		assertThat(spin.lineWins()).isEmpty();
		assertThat(spin.totalMultiplier()).isZero();
		assertThat(spin.payout()).isZero();
		assertThat(spin.outcome()).isEqualTo(SlotMachine.Outcome.LOSE);
	}

	@Test
	void singleCherryLineOnlyReturnsStake() {
		// 릴1 체리·체리·레몬(31·0·1), 릴2 체리·레몬·체리(0·1·2), 릴3 체리·벨·레몬(9·10·11): 위 줄만 체리
		SlotMachine.Spin spin = SlotMachine.spin(new int[] { 0, 1, 10 }, 300);

		assertThat(spin.lineWins()).extracting(LineWin::line).containsExactly(PayLine.TOP);
		assertThat(spin.payout()).isEqualTo(300);
		assertThat(spin.outcome()).isEqualTo(SlotMachine.Outcome.PUSH);
	}

	@Test
	void wildDoesNotJoinTwoDifferentSymbols() {
		List<List<SlotSymbol>> reels = List.of(List.of(SEVEN, SEVEN, SEVEN), List.of(WILD, WILD, WILD),
				List.of(BAR, BAR, BAR));

		assertThat(SlotMachine.lineSymbol(reels, PayLine.MIDDLE)).isNull();
	}

	/** 32³ 모든 멈춤 위치를 세어 환수율(지급 합 ÷ 스핀 금액 합)을 정확히 계산한다. */
	@Test
	void returnToPlayerIsAbout96Percent() {
		int size = SlotMachine.REEL.size();
		long multiplierSum = 0;
		long hits = 0;
		for (int a = 0; a < size; a++) {
			for (int b = 0; b < size; b++) {
				for (int c = 0; c < size; c++) {
					int total = SlotMachine.spin(new int[] { a, b, c }, 100).totalMultiplier();
					multiplierSum += total;
					hits += total > 0 ? 1 : 0;
				}
			}
		}
		long spins = (long) size * size * size;
		double rtp = (double) multiplierSum / (PayLine.values().length * spins);

		assertThat(rtp).isBetween(0.964, 0.965);
		assertThat((double) hits / spins).isBetween(0.50, 0.52);
	}

	@ParameterizedTest
	@ValueSource(longs = { 0, 50, 150, 10_150, -100 })
	void rejectsInvalidStake(long stake) {
		assertThatThrownBy(() -> SlotMachine.spin(new int[] { 0, 0, 0 }, stake))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsInvalidStops() {
		assertThatThrownBy(() -> SlotMachine.spin(new int[] { 0, 32, 0 }, 100))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SlotMachine.spin(new int[] { 0, 0 }, 100))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
