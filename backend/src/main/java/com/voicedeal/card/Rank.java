package com.voicedeal.card;

public enum Rank {
	ACE(1), TWO(2), THREE(3), FOUR(4), FIVE(5), SIX(6), SEVEN(7), EIGHT(8), NINE(9),
	TEN(10), JACK(10), QUEEN(10), KING(10);

	private final int value;

	Rank(int value) {
		this.value = value;
	}

	/** 카드에 적힌 숫자 값: A=1, 2~10은 숫자 그대로, J·Q·K=10. 게임별 점수는 각 게임이 이 값으로 계산한다. */
	public int value() {
		return value;
	}
}
