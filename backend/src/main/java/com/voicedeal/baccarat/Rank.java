package com.voicedeal.baccarat;

public enum Rank {
	ACE(1), TWO(2), THREE(3), FOUR(4), FIVE(5), SIX(6), SEVEN(7), EIGHT(8), NINE(9),
	TEN(0), JACK(0), QUEEN(0), KING(0);

	private final int points;

	Rank(int points) {
		this.points = points;
	}

	/** 바카라 점수: A=1, 2~9는 숫자 그대로, 10·J·Q·K=0. */
	public int points() {
		return points;
	}
}
