package com.voicedeal.roulette;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.voicedeal.roulette.RouletteWheel.Bet;
import com.voicedeal.roulette.RouletteWheel.Outcome;

class RouletteWheelTest {

	@Test
	void colorsFollowEuropeanWheel() {
		assertThat(RouletteWheel.RED).hasSize(18);
		assertThat(RouletteWheel.color(0)).isEqualTo("GREEN");
		assertThat(RouletteWheel.color(1)).isEqualTo("RED");
		assertThat(RouletteWheel.color(2)).isEqualTo("BLACK");
		assertThat(RouletteWheel.color(10)).isEqualTo("BLACK");
		assertThat(RouletteWheel.color(19)).isEqualTo("RED");
		assertThat(RouletteWheel.color(36)).isEqualTo("RED");
	}

	@Test
	void straightPaysThirtySixIncludingStake() {
		RouletteWheel.Spin spin = RouletteWheel.spin(17, List.of(new Bet("17", 100), new Bet("18", 100)));

		assertThat(spin.bets()).extracting("spot", "won", "payout")
				.containsExactly(tuple("17", true, 3_600L), tuple("18", false, 0L));
		assertThat(spin.total()).isEqualTo(200);
		assertThat(spin.payout()).isEqualTo(3_600);
		assertThat(spin.outcome()).isEqualTo(Outcome.WIN);
		assertThat(spin.color()).isEqualTo("BLACK");
	}

	@Test
	void outsideBetsCoverTheirNumbers() {
		// 23: 빨강·홀·19~36·2다즌·2열
		List<Bet> bets = RouletteWheel.OUTSIDE.stream().map(spot -> new Bet(spot, 100)).toList();
		RouletteWheel.Spin spin = RouletteWheel.spin(23, bets);

		assertThat(spin.bets().stream().filter(RouletteWheel.BetResult::won).map(RouletteWheel.BetResult::spot))
				.containsExactly("RED", "ODD", "HIGH", "DOZEN_2", "COLUMN_2");
		assertThat(spin.payout()).isEqualTo(3 * 200 + 2 * 300);
		assertThat(spin.outcome()).isEqualTo(Outcome.PUSH);
	}

	@Test
	void zeroLosesEveryOutsideBetButPaysStraightZero() {
		List<Bet> bets = new ArrayList<>(RouletteWheel.OUTSIDE.stream().map(spot -> new Bet(spot, 100)).toList());
		RouletteWheel.Spin spin = RouletteWheel.spin(0, bets);
		assertThat(spin.payout()).isZero();
		assertThat(spin.outcome()).isEqualTo(Outcome.LOSE);
		assertThat(spin.color()).isEqualTo("GREEN");

		assertThat(RouletteWheel.spin(0, List.of(new Bet("0", 200))).payout()).isEqualTo(7_200);
	}

	@Test
	void partialReturnIsLose() {
		RouletteWheel.Spin spin = RouletteWheel.spin(1, List.of(new Bet("RED", 100), new Bet("BLACK", 100),
				new Bet("5", 100)));

		assertThat(spin.payout()).isEqualTo(200);
		assertThat(spin.total()).isEqualTo(300);
		assertThat(spin.outcome()).isEqualTo(Outcome.LOSE);
	}

	@Test
	void everySpotReturnsThirtySixOverThirtySeven() {
		List<String> spots = new ArrayList<>(RouletteWheel.OUTSIDE);
		IntStream.range(0, 37).forEach(n -> spots.add(Integer.toString(n)));
		for (String spot : spots) {
			long returned = 0;
			for (int n = 0; n < RouletteWheel.POCKETS; n++) {
				returned += RouletteWheel.spin(n, List.of(new Bet(spot, 100))).payout();
			}
			// 37판에 100씩 걸면 3,600을 돌려받는다: 환수율 36/37 ≒ 97.30%
			assertThat(returned).as(spot).isEqualTo(3_600);
		}
	}

	@Test
	void validatesSpotsAmountsAndTotal() {
		assertThat(RouletteWheel.validate(List.of(new Bet("RED", 5_000), new Bet("0", 5_000)))).isEqualTo(10_000);
		assertThatThrownBy(() -> RouletteWheel.validate(List.of())).isInstanceOf(IllegalArgumentException.class);
		// 한 판 합계의 최대는 없다(잔액까지).
		assertThat(RouletteWheel.validate(List.of(new Bet("RED", 5_000), new Bet("BLACK", 250_000)))).isEqualTo(255_000);
		assertThatThrownBy(() -> RouletteWheel.validate(List.of(new Bet("RED", 150))))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> RouletteWheel.validate(List.of(new Bet("RED", 100), new Bet("RED", 100))))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> RouletteWheel.spin(37, List.of(new Bet("RED", 100))))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsNonAsciiDigitsSoTheSamePocketCannotBeBetTwice() {
		// 전각 "７"·아랍 숫자 "٧"·데바나가리 "७"은 Character.isDigit이 숫자로 보지만 자리 이름으로 받지 않는다.
		for (String alias : List.of("７", "٧", "७", "１７", "٠7")) {
			assertThatThrownBy(() -> RouletteWheel.validate(List.of(new Bet(alias, 100))))
					.isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> RouletteWheel.validate(List.of(new Bet("7", 100), new Bet("７", 100))))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void capsEachStakeSoTotalsAndPayoutsCannotOverflow() {
		long max = RouletteWheel.MAX_STAKE_PER_SPOT;
		assertThat(RouletteWheel.validate(List.of(new Bet("7", max)))).isEqualTo(max);
		assertThatThrownBy(() -> RouletteWheel.validate(List.of(new Bet("7", max + 100))))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> RouletteWheel.validate(List.of(new Bet("7", 9_000_000_000_000_000_000L), new Bet("8", 9_000_000_000_000_000_000L))))
				.isInstanceOf(IllegalArgumentException.class);
		// 모든 자리(49곳)에 최대 금액을 걸어도 합계·지급이 정확하다(넘침 없음). 7이면 숫자 7·RED·ODD·LOW·DOZEN_1·COLUMN_1이 이긴다.
		List<Bet> all = new ArrayList<>();
		IntStream.range(0, RouletteWheel.POCKETS).forEach(n -> all.add(new Bet(Integer.toString(n), max)));
		RouletteWheel.OUTSIDE.forEach(spot -> all.add(new Bet(spot, max)));
		var spin = RouletteWheel.spin(7, all);
		assertThat(spin.total()).isEqualTo(max * 49);
		assertThat(spin.payout()).isEqualTo(max * (36 + 2 + 2 + 2 + 3 + 3));
	}

	@ParameterizedTest
	@ValueSource(strings = { "37", "07", "-1", "", "GREEN", "red", "DOZEN_4", "COLUMN_0" })
	void rejectsUnknownSpots(String spot) {
		assertThatThrownBy(() -> RouletteWheel.validate(List.of(new Bet(spot, 100))))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
