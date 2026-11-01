package com.voicedeal.sevenpoker;

/**
 * 베팅 행동. 아무도 걸지 않았으면 체크·삥·쿼터·하프·풀·다이, 누군가 걸었으면 콜·따당·쿼터·하프·풀·다이를 할 수 있다.
 * 누군가 건 뒤의 따당·쿼터·하프·풀은 레이즈로 세며 라운드당 {@link SevenPokerRules#MAX_RAISES}번까지다.
 */
public enum SevenPokerAction {
	CHECK, BBING, CALL, DDADANG, QUARTER, HALF, FULL, DIE;

	boolean raisesPot() {
		return this == DDADANG || this == QUARTER || this == HALF || this == FULL;
	}
}
