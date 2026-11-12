package com.voicedeal.sicbo;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** 다이사이 한 판의 순수 규칙: 주사위 세 개와 자리별 베팅으로 자리별 결과와 지급액을 계산한다. */
public final class SicBoGame {

	public static final int DICE = 3;
	public static final long MIN_STAKE = 100;
	public static final long STAKE_UNIT = 100;
	/** 한 자리에 걸 수 있는 최대 금액. 관리자 잔액 수정 상한(1조)과 같아 실제로는 잔액이 먼저 막는다. */
	public static final long MAX_STAKE = 1_000_000_000_000L;

	public enum Outcome {
		WIN, LOSE
	}

	public record Bet(SicBoSpot spot, long stake) {
	}

	/** payout은 원금 포함 지급액(지면 0)이다. */
	public record BetResult(SicBoSpot spot, long stake, Outcome outcome, long payout) {
	}

	public record Roll(List<Integer> dice, int total, boolean triple, List<BetResult> bets, long totalStake,
			long totalPayout) {
	}

	private SicBoGame() {
	}

	/** 자리마다 100칩 이상 100칩 단위, 같은 자리는 한 번, 한 판 합계 100칩 이상(최대 없음, 잔액까지). 위반 시 IllegalArgumentException. */
	public static long validateBets(List<Bet> bets) {
		if (bets == null || bets.isEmpty()) {
			throw new IllegalArgumentException("at least one bet is required");
		}
		Set<SicBoSpot> spots = EnumSet.noneOf(SicBoSpot.class);
		long total = 0;
		for (Bet bet : bets) {
			if (bet == null || bet.spot() == null || !spots.add(bet.spot())) {
				throw new IllegalArgumentException("each spot must appear once");
			}
			if (bet.stake() < MIN_STAKE || bet.stake() % STAKE_UNIT != 0) {
				throw new IllegalArgumentException("stake must be at least " + MIN_STAKE + " in units of " + STAKE_UNIT);
			}
			// 잔액 상한(1조)보다 큰 금액은 어차피 걸 수 없다. 합계·지급 계산이 long을 넘지 않게 여기서 막는다(2026-11-11 점검 ⑬).
			if (bet.stake() > MAX_STAKE) {
				throw new IllegalArgumentException("stake too large: " + bet.stake());
			}
			total += bet.stake();
		}
		return total;
	}

	public static Roll roll(int[] dice, List<Bet> bets) {
		if (dice.length != DICE) {
			throw new IllegalArgumentException("dice must have " + DICE + " entries");
		}
		for (int die : dice) {
			if (die < 1 || die > 6) {
				throw new IllegalArgumentException("die out of range: " + die);
			}
		}
		long totalStake = validateBets(bets);
		List<BetResult> results = new ArrayList<>();
		long totalPayout = 0;
		for (Bet bet : bets) {
			long payout = bet.stake() * bet.spot().returnMultiple(dice);
			results.add(new BetResult(bet.spot(), bet.stake(), payout > 0 ? Outcome.WIN : Outcome.LOSE, payout));
			totalPayout += payout;
		}
		int total = dice[0] + dice[1] + dice[2];
		boolean triple = dice[0] == dice[1] && dice[1] == dice[2];
		return new Roll(List.of(dice[0], dice[1], dice[2]), total, triple, List.copyOf(results), totalStake,
				totalPayout);
	}
}
