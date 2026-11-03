package com.voicedeal.raccoonhunt;

/** 너구리 찾기 한 판의 순수 규칙: 고른 동굴과 너구리가 나온 동굴로 승패와 지급액을 계산한다. */
public final class RaccoonHuntGame {

	public static final int CAVES = 3;
	public static final long MIN_STAKE = 100;
	public static final long STAKE_UNIT = 100;
	/** 맞히면 원금 포함 2.9배(환수율 96.7%). 100칩 단위라 지급액은 항상 정수다. */
	public static final long PAYOUT_TENTHS = 29;

	public enum Outcome {
		WIN, LOSE
	}

	/** payout은 원금 포함 지급액(지면 0)이다. */
	public record Round(int cave, long stake, int entryCave, int exitCave, Outcome outcome, long payout) {
	}

	private RaccoonHuntGame() {
	}

	/** 동굴은 1~3, 금액은 100칩 이상 100칩 단위(최대 없음). 위반 시 IllegalArgumentException. */
	public static void validate(int cave, long stake) {
		if (!isCave(cave)) {
			throw new IllegalArgumentException("cave must be 1.." + CAVES);
		}
		// 최대 금액은 없다(2026-11-03 사용자 결정 "싹다 배팅제한 없애고", 잔액까지). 잔액 검사는 베팅을 받는 서비스가 한다.
		if (stake < MIN_STAKE || stake % STAKE_UNIT != 0) {
			throw new IllegalArgumentException("stake must be at least " + MIN_STAKE + " in units of " + STAKE_UNIT);
		}
	}

	public static boolean isCave(int cave) {
		return cave >= 1 && cave <= CAVES;
	}

	public static Round play(int cave, long stake, int entryCave, int exitCave) {
		validate(cave, stake);
		if (!isCave(entryCave) || !isCave(exitCave)) {
			throw new IllegalArgumentException("entry and exit caves must be 1.." + CAVES);
		}
		boolean win = cave == exitCave;
		return new Round(cave, stake, entryCave, exitCave, win ? Outcome.WIN : Outcome.LOSE,
				win ? stake * PAYOUT_TENTHS / 10 : 0);
	}
}
