package com.voicedeal.baccarat;

import java.util.Objects;

/** 원금 포함 배당: 플레이어 2배, 뱅커 1.95배(정수 연산), 타이 9배. 별도 수수료 없음. */
public final class BaccaratSettlement {

	public static final long MIN_STAKE = 100;
	public static final long MAX_STAKE = 10_000;
	public static final long STAKE_UNIT = 100;

	private BaccaratSettlement() {
	}

	public static void validateStake(long stake) {
		if (stake < MIN_STAKE || stake > MAX_STAKE || stake % STAKE_UNIT != 0) {
			throw new IllegalArgumentException(
					"stake must be " + MIN_STAKE + "~" + MAX_STAKE + " in units of " + STAKE_UNIT + ": " + stake);
		}
	}

	public static Settlement settle(BaccaratSide target, long stake, BaccaratSide winner) {
		Objects.requireNonNull(target, "target");
		Objects.requireNonNull(winner, "winner");
		validateStake(stake);

		if (target == winner) {
			long payout = switch (target) {
				case PLAYER -> stake * 2;
				case BANKER -> stake * 195 / 100;
				case TIE -> stake * 9;
			};
			return new Settlement(BetOutcome.WIN, payout);
		}
		if (winner == BaccaratSide.TIE) {
			// 무승부면 플레이어·뱅커 베팅은 원금을 돌려준다.
			return new Settlement(BetOutcome.PUSH, stake);
		}
		return new Settlement(BetOutcome.LOSE, 0);
	}
}
