package com.voicedeal.sicbo;

/**
 * 다이사이 베팅 자리 52개와 배당(마카오 표준, 2026-11-02 확정).
 * DB의 bets.target은 "SIC_BO_" + 자리 이름이다(같은 판에 자리마다 베팅 한 줄).
 */
public enum SicBoSpot {
	SMALL(Kind.SMALL, 0, 0), BIG(Kind.BIG, 0, 0), ODD(Kind.ODD, 0, 0), EVEN(Kind.EVEN, 0, 0),
	ANY_TRIPLE(Kind.ANY_TRIPLE, 0, 0),
	TOTAL_4(Kind.TOTAL, 4, 0), TOTAL_5(Kind.TOTAL, 5, 0), TOTAL_6(Kind.TOTAL, 6, 0), TOTAL_7(Kind.TOTAL, 7, 0),
	TOTAL_8(Kind.TOTAL, 8, 0), TOTAL_9(Kind.TOTAL, 9, 0), TOTAL_10(Kind.TOTAL, 10, 0), TOTAL_11(Kind.TOTAL, 11, 0),
	TOTAL_12(Kind.TOTAL, 12, 0), TOTAL_13(Kind.TOTAL, 13, 0), TOTAL_14(Kind.TOTAL, 14, 0),
	TOTAL_15(Kind.TOTAL, 15, 0), TOTAL_16(Kind.TOTAL, 16, 0), TOTAL_17(Kind.TOTAL, 17, 0),
	SINGLE_1(Kind.SINGLE, 1, 0), SINGLE_2(Kind.SINGLE, 2, 0), SINGLE_3(Kind.SINGLE, 3, 0),
	SINGLE_4(Kind.SINGLE, 4, 0), SINGLE_5(Kind.SINGLE, 5, 0), SINGLE_6(Kind.SINGLE, 6, 0),
	DOUBLE_1(Kind.DOUBLE, 1, 0), DOUBLE_2(Kind.DOUBLE, 2, 0), DOUBLE_3(Kind.DOUBLE, 3, 0),
	DOUBLE_4(Kind.DOUBLE, 4, 0), DOUBLE_5(Kind.DOUBLE, 5, 0), DOUBLE_6(Kind.DOUBLE, 6, 0),
	TRIPLE_1(Kind.TRIPLE, 1, 0), TRIPLE_2(Kind.TRIPLE, 2, 0), TRIPLE_3(Kind.TRIPLE, 3, 0),
	TRIPLE_4(Kind.TRIPLE, 4, 0), TRIPLE_5(Kind.TRIPLE, 5, 0), TRIPLE_6(Kind.TRIPLE, 6, 0),
	PAIR_12(Kind.PAIR, 1, 2), PAIR_13(Kind.PAIR, 1, 3), PAIR_14(Kind.PAIR, 1, 4), PAIR_15(Kind.PAIR, 1, 5),
	PAIR_16(Kind.PAIR, 1, 6), PAIR_23(Kind.PAIR, 2, 3), PAIR_24(Kind.PAIR, 2, 4), PAIR_25(Kind.PAIR, 2, 5),
	PAIR_26(Kind.PAIR, 2, 6), PAIR_34(Kind.PAIR, 3, 4), PAIR_35(Kind.PAIR, 3, 5), PAIR_36(Kind.PAIR, 3, 6),
	PAIR_45(Kind.PAIR, 4, 5), PAIR_46(Kind.PAIR, 4, 6), PAIR_56(Kind.PAIR, 5, 6);

	enum Kind {
		SMALL, BIG, ODD, EVEN, ANY_TRIPLE, TOTAL, SINGLE, DOUBLE, TRIPLE, PAIR
	}

	static final String TARGET_PREFIX = "SIC_BO_";

	private final Kind kind;
	private final int a;
	private final int b;

	SicBoSpot(Kind kind, int a, int b) {
		this.kind = kind;
		this.a = a;
		this.b = b;
	}

	public String target() {
		return TARGET_PREFIX + name();
	}

	/** 합계 자리의 배당(원금 제외). */
	static int totalOdds(int total) {
		return switch (total) {
			case 4, 17 -> 60;
			case 5, 16 -> 30;
			case 6, 15 -> 17;
			case 7, 14 -> 12;
			case 8, 13 -> 8;
			case 9, 10, 11, 12 -> 6;
			default -> throw new IllegalArgumentException("no total bet: " + total);
		};
	}

	/** 주사위 세 개에 대해 원금 포함 지급 배수. 0이면 진다. 단일 숫자는 맞은 개수 + 1배다. */
	public int returnMultiple(int[] dice) {
		int total = dice[0] + dice[1] + dice[2];
		boolean triple = dice[0] == dice[1] && dice[1] == dice[2];
		int countA = count(dice, a);
		return switch (kind) {
			case SMALL -> !triple && total <= 10 ? 2 : 0;
			case BIG -> !triple && total >= 11 ? 2 : 0;
			case ODD -> !triple && total % 2 == 1 ? 2 : 0;
			case EVEN -> !triple && total % 2 == 0 ? 2 : 0;
			case ANY_TRIPLE -> triple ? 31 : 0;
			case TOTAL -> total == a ? totalOdds(a) + 1 : 0;
			case SINGLE -> countA > 0 ? countA + 1 : 0;
			case DOUBLE -> countA >= 2 ? 11 : 0;
			case TRIPLE -> countA == 3 ? 181 : 0;
			case PAIR -> countA > 0 && count(dice, b) > 0 ? 6 : 0;
		};
	}

	private static int count(int[] dice, int face) {
		int n = 0;
		for (int die : dice) {
			if (die == face) {
				n++;
			}
		}
		return n;
	}
}
