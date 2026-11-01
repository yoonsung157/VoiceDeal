package com.voicedeal.sevenpoker;

/** 한국식 족보. 선언 순서가 낮은 족보 → 높은 족보다. */
public enum HandCategory {
	TOP("탑"),
	ONE_PAIR("원페어"),
	TWO_PAIR("투페어"),
	TRIPLE("트리플"),
	STRAIGHT("스트레이트"),
	BACK_STRAIGHT("백스트레이트"),
	MOUNTAIN("마운틴"),
	FLUSH("플러시"),
	FULL_HOUSE("풀하우스"),
	FOUR_CARD("포카드"),
	STRAIGHT_FLUSH("스트레이트 플러시"),
	BACK_STRAIGHT_FLUSH("백 스트레이트 플러시"),
	ROYAL_STRAIGHT_FLUSH("로열 스트레이트 플러시");

	private final String label;

	HandCategory(String label) {
		this.label = label;
	}

	public String label() {
		return label;
	}
}
