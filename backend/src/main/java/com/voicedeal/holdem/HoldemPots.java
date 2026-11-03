package com.voicedeal.holdem;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

import com.voicedeal.poker.StandardHand;

/**
 * 판 전체 정산. 좌석(엔진 좌석 번호) 순서의 목록이다.
 * returned는 아무도 받지 않아 돌려준 베팅, payouts는 돌려준 금액을 포함한 좌석별 총 지급액이다.
 * 지급 합계 + 수수료 합계 = 낸 칩 합계가 항상 성립한다.
 */
public record HoldemPots(List<Pot> pots, List<Long> returned, List<Long> payouts, long fee) {

	/** 메인 팟(첫 항목)과 사이드 팟. amount는 수수료를 떼기 전 금액, shares는 winners와 같은 순서의 받는 금액이다. */
	public record Pot(long amount, long fee, List<Integer> winners, List<Long> shares, List<Integer> eligible) {
		public Pot {
			winners = List.copyOf(winners);
			shares = List.copyOf(shares);
			eligible = List.copyOf(eligible);
		}
	}

	public HoldemPots {
		pots = List.copyOf(pots);
		returned = List.copyOf(returned);
		payouts = List.copyOf(payouts);
	}

	/**
	 * @param contributed 좌석별로 이 판에 낸 칩(블라인드 포함)
	 * @param hands 좌석별 손. 폴드한 좌석은 null이다. 남은 사람이 하나면 그 사람만 손이 있으면 된다(패를 열지 않음).
	 * @param button 버튼 좌석. 팟을 똑같이 나누고 남는 칩은 버튼 왼쪽부터 가장 가까운 승자에게 준다.
	 */
	static HoldemPots settle(long[] contributed, StandardHand[] hands, int button) {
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

		// 남은 사람이 낸 금액마다 팟을 나눈다. 폴드한 사람의 칩은 각 팟에 들어가지만 받을 수는 없다.
		TreeSet<Long> levels = new TreeSet<>();
		for (int seat = 0; seat < seats; seat++) {
			if (hands[seat] != null && paid[seat] > 0) {
				levels.add(paid[seat]);
			}
		}
		long topLiving = 0;
		for (int seat = 0; seat < seats; seat++) {
			if (hands[seat] != null) {
				topLiving = Math.max(topLiving, paid[seat]);
			}
		}
		long highest = Arrays.stream(paid).max().orElse(0);
		if (!levels.isEmpty() && topLiving < highest) {
			// 폴드한 사람이 남은 사람보다 많이 낸 칩은 마지막 팟에 넣는다.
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
			StandardHand best = null;
			for (int seat : eligible) {
				if (best == null || hands[seat].compareTo(best) > 0) {
					best = hands[seat];
				}
			}
			// 승자는 버튼 왼쪽부터 차례로 늘어놓는다(남는 칩을 앞사람에게 주기 위해).
			List<Integer> winners = new ArrayList<>();
			for (int step = 1; step <= seats; step++) {
				int seat = (button + step) % seats;
				if (eligible.contains(seat) && hands[seat].compareTo(best) == 0) {
					winners.add(seat);
				}
			}
			long fee = HoldemRules.fee(amount);
			long net = amount - fee;
			long each = net / winners.size();
			long odd = net - each * winners.size();
			List<Long> shares = new ArrayList<>();
			for (int i = 0; i < winners.size(); i++) {
				long share = each + (i < odd ? 1 : 0);
				shares.add(share);
				payouts[winners.get(i)] += share;
			}
			totalFee += fee;
			pots.add(new Pot(amount, fee, winners, shares, eligible));
		}
		return new HoldemPots(pots, toList(returned), toList(payouts), totalFee);
	}

	private static List<Long> toList(long[] values) {
		return Arrays.stream(values).boxed().toList();
	}

	public long totalPayout() {
		return payouts.stream().mapToLong(Long::longValue).sum();
	}
}
