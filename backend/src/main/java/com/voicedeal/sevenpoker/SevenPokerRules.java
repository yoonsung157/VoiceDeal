package com.voicedeal.sevenpoker;

import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;

/**
 * 2026-11-01 확정 규칙: 2~4명, 52장 1덱·판마다 새로 섞음, 한국식 진행(4장 → 버리기·초이스 → 4·5·6구 공개 → 히든),
 * 앤티·삥 100칩, 판돈 비례 베팅(라운드당 레이즈 2번, 100칩 단위 내림), 올인·사이드 팟, 팟마다 수수료 5%.
 */
public final class SevenPokerRules {

	public static final int DECKS = 1;
	public static final int MIN_SEATS = 2;
	/** 진행 중인 판도 예약된 판도 없이 이만큼(분) 활동이 없으면 방을 닫는다. 세븐 포커·홀덤·하이로우가 함께 쓴다(2026-11-11). */
	public static final int IDLE_ROOM_MINUTES = 30;
	public static final int MAX_SEATS = 4;
	public static final long ANTE = 100;
	public static final long BRING_IN = 100;
	public static final long UNIT = 100;
	public static final int MAX_RAISES = 2;
	public static final int FEE_PERCENT = 5;
	/** 방에 앉을 수 있는 최소 잔액. 엔진은 앤티만 확인하고 이 값은 방 입장에서 검사한다. */
	public static final long MIN_BUY_IN = 1_000;
	public static final int BET_SECONDS = 20;
	public static final int CHOICE_SECONDS = 15;
	public static final int FIRST_CARDS = 4;
	public static final int LAST_STREET = 7;

	private SevenPokerRules() {
	}

	/** 숫자 세기: 2~10은 숫자 그대로, J=11, Q=12, K=13, A=14. */
	public static int strength(Rank rank) {
		return rank == Rank.ACE ? 14 : rank.ordinal() + 1;
	}

	/** 한국식 무늬 순서: ♠ > ◆ > ♥ > ♣. */
	public static int strength(Suit suit) {
		return switch (suit) {
			case SPADES -> 4;
			case DIAMONDS -> 3;
			case HEARTS -> 2;
			case CLUBS -> 1;
		};
	}

	static long floorToUnit(long amount) {
		return amount / UNIT * UNIT;
	}

	/** 팟 수수료. 팟이 100 단위면 정확히 5칩 단위이고, 올인으로 단위가 어긋나면 내림한다. */
	static long fee(long pot) {
		return pot * FEE_PERCENT / 100;
	}
}
