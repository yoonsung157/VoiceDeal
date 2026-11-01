package com.voicedeal.sevenpoker;

import static com.voicedeal.sevenpoker.SevenPokerRules.strength;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.voicedeal.card.Card;

/**
 * 한국식 족보 판정. 7장이면 가장 좋은 5장, 5장보다 적으면(공개 카드로 선 정하기) 가진 카드 그대로 판정한다.
 * 같은 족보끼리는 족보를 이루는 카드(cards)의 숫자를 중요한 순서대로 비교하고, 숫자까지 같으면 그 첫 카드의 무늬로 가린다.
 * 나머지 카드(키커)는 비교하지 않는다. 덱이 하나라 서로 다른 사람의 손은 항상 승부가 난다.
 */
public record PokerHand(HandCategory category, List<Card> cards) implements Comparable<PokerHand> {

	private static final Comparator<Card> HIGH_FIRST = Comparator.<Card>comparingInt(card -> strength(card.rank()))
			.thenComparingInt(card -> strength(card.suit()))
			.reversed();

	public PokerHand {
		cards = List.copyOf(cards);
	}

	public static PokerHand evaluate(List<Card> cards) {
		if (cards.isEmpty() || cards.size() > 7) {
			throw new IllegalArgumentException("cards: " + cards.size());
		}
		if (cards.size() <= 5) {
			return evaluateExact(cards);
		}
		return best(cards, 0, new ArrayList<>(5), null);
	}

	/** 5장 조합(7장이면 21가지)을 모두 판정해 가장 높은 손을 고른다. */
	private static PokerHand best(List<Card> cards, int from, List<Card> picked, PokerHand best) {
		if (picked.size() == 5) {
			PokerHand hand = evaluateExact(picked);
			return best == null || hand.compareTo(best) > 0 ? hand : best;
		}
		for (int i = from; i <= cards.size() - (5 - picked.size()); i++) {
			picked.add(cards.get(i));
			best = best(cards, i + 1, picked, best);
			picked.remove(picked.size() - 1);
		}
		return best;
	}

	private static PokerHand evaluateExact(List<Card> cards) {
		List<Card> sorted = new ArrayList<>(cards);
		sorted.sort(HIGH_FIRST);
		boolean flush = sorted.size() == 5 && sorted.stream().map(Card::suit).distinct().count() == 1;
		boolean distinct = sorted.stream().map(card -> strength(card.rank())).distinct().count() == sorted.size();
		boolean straight = false;
		boolean back = false;
		if (sorted.size() == 5 && distinct) {
			int high = strength(sorted.get(0).rank());
			int low = strength(sorted.get(4).rank());
			straight = high - low == 4;
			back = high == 14 && strength(sorted.get(1).rank()) == 5;
		}
		if (straight || back) {
			// 백스트레이트는 A를 첫 카드로 두어 무늬 비교에 A를 쓴다. 정렬상 이미 A가 맨 앞이다.
			boolean mountain = straight && strength(sorted.get(0).rank()) == 14;
			HandCategory category;
			if (flush) {
				category = mountain ? HandCategory.ROYAL_STRAIGHT_FLUSH
						: back ? HandCategory.BACK_STRAIGHT_FLUSH : HandCategory.STRAIGHT_FLUSH;
			}
			else {
				category = mountain ? HandCategory.MOUNTAIN : back ? HandCategory.BACK_STRAIGHT : HandCategory.STRAIGHT;
			}
			return new PokerHand(category, sorted);
		}

		// 숫자별 묶음을 (장수 많은 순, 숫자 높은 순)으로 늘어놓는다. 묶음 안은 무늬 높은 순이다.
		Map<Integer, List<Card>> byRank = new TreeMap<>(Comparator.reverseOrder());
		for (Card card : sorted) {
			byRank.computeIfAbsent(strength(card.rank()), key -> new ArrayList<>()).add(card);
		}
		List<List<Card>> groups = new ArrayList<>(byRank.values());
		groups.sort(Comparator.comparingInt(List<Card>::size).reversed());
		int first = groups.get(0).size();
		int second = groups.size() > 1 ? groups.get(1).size() : 0;

		if (first == 4) {
			return new PokerHand(HandCategory.FOUR_CARD, groups.get(0));
		}
		if (first == 3 && second >= 2) {
			return new PokerHand(HandCategory.FULL_HOUSE, concat(groups.get(0), groups.get(1).subList(0, 2)));
		}
		if (flush) {
			return new PokerHand(HandCategory.FLUSH, sorted);
		}
		if (first == 3) {
			return new PokerHand(HandCategory.TRIPLE, groups.get(0));
		}
		if (first == 2 && second == 2) {
			return new PokerHand(HandCategory.TWO_PAIR, concat(groups.get(0), groups.get(1)));
		}
		if (first == 2) {
			return new PokerHand(HandCategory.ONE_PAIR, groups.get(0));
		}
		return new PokerHand(HandCategory.TOP, List.of(sorted.get(0)));
	}

	private static List<Card> concat(List<Card> a, List<Card> b) {
		List<Card> joined = new ArrayList<>(a);
		joined.addAll(b);
		return joined;
	}

	@Override
	public int compareTo(PokerHand other) {
		int byCategory = category.compareTo(other.category);
		if (byCategory != 0) {
			return byCategory;
		}
		for (int i = 0; i < Math.min(cards.size(), other.cards.size()); i++) {
			int byRank = Integer.compare(strength(cards.get(i).rank()), strength(other.cards.get(i).rank()));
			if (byRank != 0) {
				return byRank;
			}
		}
		// 서로 다른 사람의 손은 첫 카드 무늬에서 갈린다. 뒤 카드까지 보는 것은 한 사람의 7장 중 같은 손을 고를 때
		// 높은 무늬 쪽을 일정하게 고르기 위해서다.
		for (int i = 0; i < Math.min(cards.size(), other.cards.size()); i++) {
			int bySuit = Integer.compare(strength(cards.get(i).suit()), strength(other.cards.get(i).suit()));
			if (bySuit != 0) {
				return bySuit;
			}
		}
		return 0;
	}
}
