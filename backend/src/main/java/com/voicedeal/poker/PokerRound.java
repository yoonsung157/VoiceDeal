package com.voicedeal.poker;

/**
 * 포커 방 공통 처리({@link PokerRoomService})가 판 엔진에서 읽는 것. 세븐 포커·하이로우({@code StudRound})와
 * 홀덤({@code HoldemRound}) 엔진이 같은 이름으로 이미 가진 메서드다. 진행 단계 이름 BETTING·SETTLED도 세 엔진이 같다.
 */
public interface PokerRound {

	Enum<?> phase();

	/** 지금 행동할 엔진 좌석. 없으면 -1. */
	int actor();

	boolean folded(int seat);

	long stack(int seat);

	/** 이 판에 낸 칩(판을 열 때의 앤티·블라인드 포함). */
	long contributed(int seat);

	default boolean betting() {
		return "BETTING".equals(phase().name());
	}

	default boolean settled() {
		return "SETTLED".equals(phase().name());
	}
}
