package com.voicedeal.holdem;

/**
 * 2026-11-03 확정 규칙(PROJECT.md "텍사스 홀덤 규칙"): 노리밋, 한 방 2~6명, 블라인드 50/100, 52장 1덱·판마다 새로 섞음,
 * 표준 족보(무늬로 가리지 않고 같으면 팟을 나눔), 올인·사이드 팟, 팟마다 수수료 5%(세븐 포커와 같음).
 */
public final class HoldemRules {

	public static final int DECKS = 1;
	public static final int MIN_SEATS = 2;
	public static final int MAX_SEATS = 6;
	public static final long SMALL_BLIND = 50;
	public static final long BIG_BLIND = 100;
	/** 베팅·레이즈 금액 단위(스몰 블라인드). 남은 칩 전부를 거는 올인만 단위가 어긋날 수 있다. */
	public static final long UNIT = 50;
	public static final int FEE_PERCENT = 5;
	/** 방에 앉을 수 있는 최소 잔액(빅 블라인드 20배). 엔진은 블라인드만 확인하고 이 값은 방 입장에서 검사한다. */
	public static final long MIN_BUY_IN = 2_000;
	public static final int BET_SECONDS = 20;
	public static final int HOLE_CARDS = 2;
	/** 프리플롭 0, 플롭 1, 턴 2, 리버 3. */
	public static final int RIVER = 3;

	private HoldemRules() {
	}

	/** 팟 수수료. 내림한다. */
	static long fee(long pot) {
		return pot * FEE_PERCENT / 100;
	}
}
