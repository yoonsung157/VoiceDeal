package com.voicedeal.crash;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.random.RandomGenerator;

/**
 * 크래시 배수 규칙. 배수는 오르기 시작한 뒤 t초에 e^(GROWTH·t)이고(2배 약 6.9초, 100배 약 46초), 판을 열 때 정한 터지는 배수에서 멈춘다.
 * 터지는 배수는 "X배 이상 갈 확률 = 0.97 ÷ X"가 되게 뽑는다(어디서 멈춰도 기대 지급 97%). 1.00배 아래로 나오면 1.00배(바로 터짐),
 * 100배 이상이면 100배에 닿아 남은 사람 모두 100배를 받는다(2026-11-03 사용자 결정 "최대배수는 100배").
 */
public final class CrashRules {

	/** 배수가 오르는 빠르기(초당 지수). 화면도 이 값으로 배수를 그린다. */
	public static final double GROWTH = 0.1;
	public static final BigDecimal MAX = new BigDecimal("100.00");
	public static final BigDecimal MIN_AUTO = new BigDecimal("1.01");
	static final double RETURN_RATE = 0.97;

	private CrashRules() {
	}

	/** u는 [0, 1) 균등 난수. */
	static BigDecimal crashPoint(double u) {
		double raw = RETURN_RATE / (1 - u);
		if (raw >= MAX.doubleValue()) {
			return MAX;
		}
		BigDecimal point = BigDecimal.valueOf(Math.floor(raw * 100) / 100).setScale(2, RoundingMode.FLOOR);
		return point.compareTo(BigDecimal.ONE) < 0 ? BigDecimal.ONE.setScale(2) : point;
	}

	static BigDecimal crashPoint(RandomGenerator random) {
		return crashPoint(random.nextDouble());
	}

	/** 오르기 시작한 뒤 elapsedSeconds초의 배수(0.01 단위 내림, 1.00~100.00). */
	static BigDecimal multiplierAt(double elapsedSeconds) {
		double value = Math.exp(GROWTH * Math.max(0, elapsedSeconds));
		BigDecimal m = BigDecimal.valueOf(Math.floor(value * 100) / 100).setScale(2, RoundingMode.FLOOR);
		return m.min(MAX).max(BigDecimal.ONE.setScale(2));
	}

	/** 원금 포함 지급액. 금액은 100칩 단위이고 배수는 0.01 단위라 나누어떨어진다. */
	static long payout(long stake, BigDecimal multiplier) {
		return BigDecimal.valueOf(stake).multiply(multiplier).setScale(0, RoundingMode.FLOOR).longValueExact();
	}

	/** 자동 멈춤이 이기는지. 터지는 배수보다 낮게 잡았거나, 100배에 닿은 판이면 이긴다. */
	static boolean autoWins(BigDecimal auto, BigDecimal crashPoint) {
		return auto.compareTo(crashPoint) < 0 || crashPoint.compareTo(MAX) == 0;
	}

	/** 자동 멈춤 배수가 맞는지(1.01~100.00, 0.01 단위). null은 직접 멈춤이라 맞다. */
	static boolean validAuto(BigDecimal auto) {
		return auto == null || (auto.compareTo(MIN_AUTO) >= 0 && auto.compareTo(MAX) <= 0
				&& auto.stripTrailingZeros().scale() <= 2);
	}

	static String rulesSnapshot() {
		return "{\"game\":\"CRASH\",\"growth\":" + GROWTH + ",\"returnRate\":" + RETURN_RATE + ",\"max\":100}";
	}
}
