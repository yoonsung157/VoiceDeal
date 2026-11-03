package com.voicedeal.hilo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

import com.voicedeal.sevenpoker.PokerHand;
import com.voicedeal.sevenpoker.SevenPokerRules;

/**
 * 하이로우 판 전체 정산. 좌석 번호 순서의 목록이다. 팟(메인·사이드)을 나누는 방법은 세븐 포커와 같고,
 * 팟마다 수수료 5%를 뗀 나머지를 하이 승자와 로우 승자가 반씩 나눈다(남는 1칩은 하이). 한쪽에 받을 사람이 없으면 다른 쪽이 전부 받는다.
 * 스윙은 그 팟의 하이·로우를 모두 혼자 이겨야 전부 받고, 아니면 그 팟에서 아무것도 받지 못한다(남은 사람끼리 다시 가린다).
 * 지급 합계 + 수수료 합계 = 낸 칩 합계가 항상 성립한다.
 */
public record HiLoSettlement(List<Pot> pots, List<Long> returned, List<Long> payouts, long fee) {

	/** 한 사람이 한 팟에서 받은 몫. side는 HIGH·LOW·ALL(혼자 남음·한쪽만 있음·스윙 성공)이다. */
	public record Share(int seat, String side, long amount) {
	}

	/** amount는 수수료를 떼기 전 금액이다. */
	public record Pot(long amount, long fee, List<Share> shares, List<Integer> eligible) {
		public Pot {
			shares = List.copyOf(shares);
			eligible = List.copyOf(eligible);
		}
	}

	public HiLoSettlement {
		pots = List.copyOf(pots);
		returned = List.copyOf(returned);
		payouts = List.copyOf(payouts);
	}

	/**
	 * @param contributed 좌석별로 이 판에 낸 칩(앤티 포함)
	 * @param highs 좌석별 하이 패. 다이한 좌석은 null이다.
	 * @param lows 좌석별 로우 패. 로우가 없거나 다이했으면 null이다.
	 * @param declared 좌석별 선언. 혼자 남아 이긴 판(선언 없음)은 모두 null이다.
	 */
	static HiLoSettlement settle(long[] contributed, PokerHand[] highs, LowHand[] lows, Declaration[] declared) {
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

		TreeSet<Long> levels = new TreeSet<>();
		long topLiving = 0;
		for (int seat = 0; seat < seats; seat++) {
			if (highs[seat] != null) {
				if (paid[seat] > 0) {
					levels.add(paid[seat]);
				}
				topLiving = Math.max(topLiving, paid[seat]);
			}
		}
		long highest = Arrays.stream(paid).max().orElse(0);
		if (!levels.isEmpty() && topLiving < highest) {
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
				if (highs[seat] != null && paid[seat] >= Math.min(level, topLiving)) {
					eligible.add(seat);
				}
			}
			previous = level;
			if (amount == 0) {
				continue;
			}
			long fee = amount * SevenPokerRules.FEE_PERCENT / 100;
			totalFee += fee;
			List<Share> shares = split(amount - fee, eligible, highs, lows, declared);
			for (Share share : shares) {
				payouts[share.seat()] += share.amount();
			}
			pots.add(new Pot(amount, fee, shares, eligible));
		}
		return new HiLoSettlement(pots, toList(returned), toList(payouts), totalFee);
	}

	/** 한 팟의 순 금액을 나눈다. */
	private static List<Share> split(long net, List<Integer> eligible, PokerHand[] highs, LowHand[] lows,
			Declaration[] declared) {
		if (eligible.size() == 1 || declared[eligible.get(0)] == null) {
			return List.of(new Share(bestHigh(eligible, highs), "ALL", net));
		}
		List<Integer> highSide = new ArrayList<>();
		List<Integer> lowSide = new ArrayList<>();
		for (int seat : eligible) {
			if (declared[seat].high()) {
				highSide.add(seat);
			}
			if (declared[seat].low() && lows[seat] != null) {
				lowSide.add(seat);
			}
		}
		// 스윙은 하이·로우를 모두 혼자 이겨야 한다. 못 이긴 스윙은 이 팟에서 빠지고 남은 사람끼리 가린다.
		List<Integer> failed = new ArrayList<>();
		for (int seat : eligible) {
			if (declared[seat] == Declaration.SWING) {
				boolean winsHigh = bestHigh(highSide, highs) == seat;
				List<Integer> lowWinners = bestLows(lowSide, lows);
				boolean winsLow = lowWinners.size() == 1 && lowWinners.get(0) == seat;
				if (winsHigh && winsLow) {
					return List.of(new Share(seat, "ALL", net));
				}
				failed.add(seat);
			}
		}
		highSide.removeAll(failed);
		lowSide.removeAll(failed);
		if (highSide.isEmpty() && lowSide.isEmpty()) {
			// 모두 스윙에 실패했으면 선언과 상관없이 가장 높은 하이가 받는다.
			return List.of(new Share(bestHigh(eligible, highs), "ALL", net));
		}
		if (lowSide.isEmpty()) {
			return List.of(new Share(bestHigh(highSide, highs), "ALL", net));
		}
		List<Integer> lowWinners = bestLows(lowSide, lows);
		if (highSide.isEmpty()) {
			return evenly(net, lowWinners, "ALL");
		}
		long lowHalf = net / 2;
		List<Share> shares = new ArrayList<>();
		shares.add(new Share(bestHigh(highSide, highs), "HIGH", net - lowHalf));
		shares.addAll(evenly(lowHalf, lowWinners, "LOW"));
		return shares;
	}

	private static int bestHigh(List<Integer> seats, PokerHand[] highs) {
		int best = seats.get(0);
		for (int seat : seats) {
			if (highs[seat].compareTo(highs[best]) > 0) {
				best = seat;
			}
		}
		return best;
	}

	/** 가장 좋은 로우를 가진 사람들(같으면 여럿). */
	private static List<Integer> bestLows(List<Integer> seats, LowHand[] lows) {
		List<Integer> winners = new ArrayList<>();
		LowHand best = null;
		for (int seat : seats) {
			int cmp = best == null ? 1 : lows[seat].compareTo(best);
			if (cmp > 0) {
				best = lows[seat];
				winners.clear();
				winners.add(seat);
			}
			else if (cmp == 0) {
				winners.add(seat);
			}
		}
		return winners;
	}

	/** 똑같이 나누고 남는 칩은 앞 좌석부터 1칩씩 준다. */
	private static List<Share> evenly(long amount, List<Integer> winners, String side) {
		List<Share> shares = new ArrayList<>();
		long each = amount / winners.size();
		long odd = amount - each * winners.size();
		for (int i = 0; i < winners.size(); i++) {
			shares.add(new Share(winners.get(i), side, each + (i < odd ? 1 : 0)));
		}
		return shares;
	}

	private static List<Long> toList(long[] values) {
		return Arrays.stream(values).boxed().toList();
	}

	public long totalPayout() {
		return payouts.stream().mapToLong(Long::longValue).sum();
	}
}
