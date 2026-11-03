package com.voicedeal.hilo;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;

/**
 * 하이로우의 로우 패(PROJECT.md "하이로우 규칙"). 숫자만 보며 A는 1이고 무늬·스트레이트·플러시는 상관없다.
 * 7장 중 숫자가 서로 다른 5장을 가장 낮게 고른다. 비교는 가장 높은 숫자부터 차례로 하며 낮을수록 좋다(A-2-3-4-5 "골프"가 최고).
 * 숫자가 다른 카드가 5장보다 적으면 로우가 없다. values는 높은 숫자부터다.
 */
public record LowHand(List<Integer> values) implements Comparable<LowHand> {

	public LowHand {
		values = List.copyOf(values);
	}

	/** A=1, 2~10은 숫자, J=11, Q=12, K=13. */
	public static int value(Rank rank) {
		return rank.ordinal() + 1;
	}

	public static Optional<LowHand> best(List<Card> cards) {
		TreeSet<Integer> distinct = new TreeSet<>();
		for (Card card : cards) {
			distinct.add(value(card.rank()));
		}
		if (distinct.size() < 5) {
			return Optional.empty();
		}
		List<Integer> lowest = new ArrayList<>(distinct).subList(0, 5);
		List<Integer> highFirst = new ArrayList<>(lowest);
		java.util.Collections.reverse(highFirst);
		return Optional.of(new LowHand(highFirst));
	}

	/** 더 좋은(낮은) 로우가 크다. 같으면 0. */
	@Override
	public int compareTo(LowHand other) {
		for (int i = 0; i < 5; i++) {
			int diff = Integer.compare(other.values.get(i), values.get(i));
			if (diff != 0) {
				return diff;
			}
		}
		return 0;
	}

	/** "7 로우"처럼 가장 높은 숫자로 부르는 이름. A-2-3-4-5는 "골프". */
	public String label() {
		if (values.equals(List.of(5, 4, 3, 2, 1))) {
			return "골프(A-5 로우)";
		}
		int top = values.get(0);
		String name = switch (top) {
			case 11 -> "J";
			case 12 -> "Q";
			case 13 -> "K";
			default -> Integer.toString(top);
		};
		return name + " 로우";
	}
}
