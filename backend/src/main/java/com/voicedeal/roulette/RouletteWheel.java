package com.voicedeal.roulette;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 유럽식(0 하나, 37칸) 룰렛의 순수 규칙. 결과 숫자와 자리별 베팅을 받아 자리별 지급과 합계를 계산한다.
 * 자리 이름은 숫자 "0"~"36"과 바깥 베팅 RED·BLACK·ODD·EVEN·LOW·HIGH·DOZEN_1~3·COLUMN_1~3이다.
 */
public final class RouletteWheel {

	public static final int POCKETS = 37;
	public static final long MIN_TOTAL = 100;
	public static final long STAKE_UNIT = 100;
	/**
	 * 자리 하나에 걸 수 있는 최대 금액(1조 칩). 실제 잔액보다 훨씬 크지만, 합계·지급 계산이 long을 넘지 않게 막는다
	 * (2026-11-11 점검: 상한이 없으면 큰 금액 여러 개의 합이 넘쳐 작은 합계로 보이고, 이기면 큰 지급이 나갈 수 있었다).
	 */
	public static final long MAX_STAKE_PER_SPOT = 1_000_000_000_000L;

	public static final Set<Integer> RED = Set.of(1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36);

	/** 바깥 베팅 자리 이름. 숫자 자리는 "0"~"36"이다. */
	public static final List<String> OUTSIDE = List.of("RED", "BLACK", "ODD", "EVEN", "LOW", "HIGH", "DOZEN_1",
			"DOZEN_2", "DOZEN_3", "COLUMN_1", "COLUMN_2", "COLUMN_3");

	/** 지급이 합계보다 많으면 WIN, 같으면 PUSH, 적으면(0 포함) LOSE. */
	public enum Outcome {
		WIN, PUSH, LOSE
	}

	public record Bet(String spot, long amount) {
	}

	public record BetResult(String spot, long amount, int multiplier, boolean won, long payout) {
	}

	public record Spin(int number, String color, List<BetResult> bets, long total, long payout, Outcome outcome) {
	}

	private RouletteWheel() {
	}

	/** 자리 이름·금액·합계를 검사하고 합계를 돌려준다. */
	public static long validate(List<Bet> bets) {
		if (bets == null || bets.isEmpty()) {
			throw new IllegalArgumentException("bets must not be empty");
		}
		Set<String> seen = new HashSet<>();
		long total = 0;
		for (Bet bet : bets) {
			if (bet == null || bet.spot() == null) {
				throw new IllegalArgumentException("bet spot is required");
			}
			multiplier(bet.spot());
			if (!seen.add(bet.spot())) {
				throw new IllegalArgumentException("duplicate spot: " + bet.spot());
			}
			if (bet.amount() < STAKE_UNIT || bet.amount() % STAKE_UNIT != 0) {
				throw new IllegalArgumentException("amount must be in units of " + STAKE_UNIT + ": " + bet.amount());
			}
			if (bet.amount() > MAX_STAKE_PER_SPOT) {
				throw new IllegalArgumentException("amount too large: " + bet.amount());
			}
			try {
				total = Math.addExact(total, bet.amount());
			} catch (ArithmeticException e) {
				throw new IllegalArgumentException("total too large", e);
			}
		}
		if (total < MIN_TOTAL) {
			throw new IllegalArgumentException("total must be at least " + MIN_TOTAL);
		}
		return total;
	}

	public static Spin spin(int number, List<Bet> bets) {
		long total = validate(bets);
		if (number < 0 || number >= POCKETS) {
			throw new IllegalArgumentException("number out of range: " + number);
		}
		List<BetResult> results = new ArrayList<>();
		long payout = 0;
		for (Bet bet : bets) {
			int multiplier = multiplier(bet.spot());
			boolean won = covers(bet.spot(), number);
			long betPayout = won ? Math.multiplyExact(bet.amount(), (long) multiplier) : 0;
			results.add(new BetResult(bet.spot(), bet.amount(), multiplier, won, betPayout));
			payout = Math.addExact(payout, betPayout);
		}
		Outcome outcome = payout > total ? Outcome.WIN : payout == total ? Outcome.PUSH : Outcome.LOSE;
		return new Spin(number, color(number), List.copyOf(results), total, payout, outcome);
	}

	public static String color(int number) {
		return number == 0 ? "GREEN" : RED.contains(number) ? "RED" : "BLACK";
	}

	/** 원금을 포함한 배당. 모르는 자리면 IllegalArgumentException. */
	public static int multiplier(String spot) {
		if (number(spot) >= 0) {
			return 36;
		}
		return switch (spot) {
			case "RED", "BLACK", "ODD", "EVEN", "LOW", "HIGH" -> 2;
			case "DOZEN_1", "DOZEN_2", "DOZEN_3", "COLUMN_1", "COLUMN_2", "COLUMN_3" -> 3;
			default -> throw new IllegalArgumentException("unknown spot: " + spot);
		};
	}

	/** 0은 숫자 0 베팅만 이긴다. */
	static boolean covers(String spot, int n) {
		int straight = number(spot);
		if (straight >= 0) {
			return straight == n;
		}
		if (n == 0) {
			return false;
		}
		return switch (spot) {
			case "RED" -> RED.contains(n);
			case "BLACK" -> !RED.contains(n);
			case "ODD" -> n % 2 == 1;
			case "EVEN" -> n % 2 == 0;
			case "LOW" -> n <= 18;
			case "HIGH" -> n >= 19;
			case "DOZEN_1" -> n <= 12;
			case "DOZEN_2" -> n >= 13 && n <= 24;
			case "DOZEN_3" -> n >= 25;
			case "COLUMN_1" -> n % 3 == 1;
			case "COLUMN_2" -> n % 3 == 2;
			case "COLUMN_3" -> n % 3 == 0;
			default -> throw new IllegalArgumentException("unknown spot: " + spot);
		};
	}

	/**
	 * "0"~"36"이면 그 숫자, 아니면 -1. "07"처럼 앞에 0이 붙은 표기는 받지 않는다.
	 * 숫자는 ASCII 0~9만 받는다. Character.isDigit은 전각 "７"·아랍 숫자 "٧"도 숫자로 봐서, 같은 칸을 다른 자리 이름으로
	 * 여러 번 걸어 중복 검사를 피할 수 있었다(2026-11-11 점검).
	 */
	private static int number(String spot) {
		if (spot.isEmpty() || spot.length() > 2 || !spot.chars().allMatch(c -> c >= '0' && c <= '9')
				|| (spot.length() == 2 && spot.charAt(0) == '0')) {
			return -1;
		}
		int n = Integer.parseInt(spot);
		return n < POCKETS ? n : -1;
	}
}
