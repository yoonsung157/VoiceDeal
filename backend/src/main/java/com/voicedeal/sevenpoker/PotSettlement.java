package com.voicedeal.sevenpoker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/**
 * 판 전체 정산. 좌석 번호 순서의 목록이다.
 * returned는 아무도 받지 않아 돌려준 베팅, payouts는 돌려준 금액을 포함한 좌석별 총 지급액이다.
 * 지급 합계 + 수수료 합계 = 낸 칩 합계가 항상 성립한다.
 */
public record PotSettlement(List<Pot> pots, List<Long> returned, List<Long> payouts, long fee) {

	/** 메인 팟(첫 항목)과 사이드 팟. amount는 수수료를 떼기 전 금액이다. */
	public record Pot(long amount, long fee, int winner, List<Integer> eligible) {

		public Pot {
			eligible = List.copyOf(eligible);
		}
	}

	public PotSettlement {
		pots = List.copyOf(pots);
		returned = List.copyOf(returned);
		payouts = List.copyOf(payouts);
	}

	/**
	 * @param contributed 좌석별로 이 판에 낸 칩(앤티 포함)
	 * @param hands 좌석별 손. 다이한 좌석은 null이다. 남은 사람이 하나면 그 사람만 손이 있으면 된다.
	 */
	static PotSettlement settle(long[] contributed, PokerHand[] hands) {
		int seats = contributed.length;
		long[] paid = contributed.clone();
		long[] returned = new long[seats];
		long[] payouts = new long[seats];

		// 가장 많이 낸 사람의 몫 중 두 번째로 많이 낸 사람보다 많은 부분은 아무도 받지 않았으니 돌려준다.
		int top = 0;
		for (int seat = 1; seat < seats; seat++) {
			if (paid[seat] > paid[top]) {
				top = seat;
			}
		}
		long second = 0;
		for (int seat = 0; seat < seats; seat++) {
			if (seat != top) {
				second = Math.max(second, paid[seat]);
			}
		}
		returned[top] = paid[top] - second;
		paid[top] = second;
		payouts[top] += returned[top];

		// 남은 사람이 낸 금액마다 팟을 나눈다. 다이한 사람의 칩은 각 팟에 들어가지만 받을 수는 없다.
		TreeSet<Long> levels = new TreeSet<>();
		for (int seat = 0; seat < seats; seat++) {
			if (hands[seat] != null && paid[seat] > 0) {
				levels.add(paid[seat]);
			}
		}
		long topLiving = maxLiving(paid, hands);
		long highest = Arrays.stream(paid).max().orElse(0);
		if (!levels.isEmpty() && topLiving < highest) {
			// 다이한 사람이 남은 사람보다 많이 낸 경우는 위 반환으로 생기지 않지만, 생기면 마지막 팟에 넣는다.
			levels.remove(levels.last());
			levels.add(highest);
		}

		List<Pot> pots = new ArrayList<>();
		long totalFee = 0;
		long previous = 0;
		for (long level : levels) {
			long amount = 0;
			List<Integer> eligible = new ArrayList<>();
			for (int seat = 0; seat < seats; seat++) {
				amount += Math.min(paid[seat], level) - Math.min(paid[seat], previous);
				if (hands[seat] != null && paid[seat] >= Math.min(level, topLiving)) {
					eligible.add(seat);
				}
			}
			previous = level;
			if (amount == 0) {
				continue;
			}
			int winner = eligible.get(0);
			for (int seat : eligible) {
				if (hands[seat].compareTo(hands[winner]) > 0) {
					winner = seat;
				}
			}
			long fee = SevenPokerRules.fee(amount);
			totalFee += fee;
			payouts[winner] += amount - fee;
			pots.add(new Pot(amount, fee, winner, eligible));
		}
		return new PotSettlement(pots, toList(returned), toList(payouts), totalFee);
	}

	private static long maxLiving(long[] paid, PokerHand[] hands) {
		long max = 0;
		for (int seat = 0; seat < paid.length; seat++) {
			if (hands[seat] != null) {
				max = Math.max(max, paid[seat]);
			}
		}
		return max;
	}

	private static List<Long> toList(long[] values) {
		return Arrays.stream(values).boxed().toList();
	}

	public long totalPayout() {
		return payouts.stream().mapToLong(Long::longValue).sum();
	}
}
