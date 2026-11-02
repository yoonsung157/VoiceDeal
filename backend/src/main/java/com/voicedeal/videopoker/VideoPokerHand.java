package com.voicedeal.videopoker;

/** Jacks or Better 족보와 8/5 배당(원금 포함 배수). 선언 순서가 높은 족보 → 낮은 족보다. */
public enum VideoPokerHand {
	ROYAL_FLUSH("로열 플러시", 250),
	STRAIGHT_FLUSH("스트레이트 플러시", 50),
	FOUR_OF_A_KIND("포카드", 25),
	FULL_HOUSE("풀하우스", 8),
	FLUSH("플러시", 5),
	STRAIGHT("스트레이트", 4),
	THREE_OF_A_KIND("트리플", 3),
	TWO_PAIR("투페어", 2),
	JACKS_OR_BETTER("잭 이상 원페어", 1),
	NOTHING("꽝", 0);

	private final String label;
	private final int multiplier;

	VideoPokerHand(String label, int multiplier) {
		this.label = label;
		this.multiplier = multiplier;
	}

	public String label() {
		return label;
	}

	/** 판돈에 곱해 돌려주는 배수. 1은 원금만 돌려받는다. */
	public int multiplier() {
		return multiplier;
	}
}
