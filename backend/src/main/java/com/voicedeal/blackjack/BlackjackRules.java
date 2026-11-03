package com.voicedeal.blackjack;

/**
 * 2026-10-31 확정 규칙: 6덱·매 판 새로 셔플, 딜러 소프트 17 히트(H17), 블랙잭 3:2, 딜러 A·10 피크,
 * 스플릿 한 번(최대 2손, 에이스 스플릿은 손당 한 장), 스플릿 후 더블 허용, 보험은 원 베팅의 정확히 절반·2:1, 서렌더 없음.
 */
public final class BlackjackRules {

	public static final int DECKS = 6;
	public static final long MIN_STAKE = 100;
	public static final long STAKE_UNIT = 100;
	public static final int MAX_HANDS = 2;

	private BlackjackRules() {
	}

	public static void validateStake(long stake) {
		// 최대 금액은 없다(2026-11-03 사용자 결정 "싹다 배팅제한 없애고", 잔액까지). 잔액 검사는 베팅을 받는 서비스가 한다.
		if (stake < MIN_STAKE || stake % STAKE_UNIT != 0) {
			throw new IllegalArgumentException(
					"stake must be at least " + MIN_STAKE + " in units of " + STAKE_UNIT + ": " + stake);
		}
	}

	/** 보험 금액은 원 베팅의 정확히 절반이다. 베팅이 100 단위라 50 단위가 될 수 있다. */
	public static long insuranceAmount(long stake) {
		return stake / 2;
	}

	/** 원금 포함 총 지급액. 블랙잭은 3:2라 100 단위 베팅이면 항상 정수다. */
	static long payout(HandOutcome outcome, long stake) {
		return switch (outcome) {
			case BLACKJACK -> stake * 5 / 2;
			case WIN -> stake * 2;
			case PUSH -> stake;
			case LOSE -> 0;
		};
	}
}
