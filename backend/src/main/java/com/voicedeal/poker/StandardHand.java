package com.voicedeal.poker;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;

/**
 * 국제 표준 포커 족보(텍사스 홀덤·얼티밋 홀덤). 세븐 포커의 한국식 족보({@code sevenpoker.PokerHand})와 달리
 * 무늬로 승부를 가리지 않고, 같은 족보면 키커까지 숫자로 비교해 똑같으면 무승부다. A는 가장 높고 A-2-3-4-5(휠)에서만 1로 쓴다.
 * score는 족보와 비교할 숫자 5개를 한 값으로 묶은 것이라 크면 이긴다.
 */
public record StandardHand(Category category, List<Card> cards, long score) implements Comparable<StandardHand> {

	/** 선언 순서가 낮은 족보 → 높은 족보다. 로열 플러시는 A가 가장 높은 스트레이트 플러시다. */
	public enum Category {
		HIGH_CARD("하이카드"), ONE_PAIR("원페어"), TWO_PAIR("투페어"), THREE_OF_A_KIND("트리플"), STRAIGHT("스트레이트"),
		FLUSH("플러시"), FULL_HOUSE("풀하우스"), FOUR_OF_A_KIND("포카드"), STRAIGHT_FLUSH("스트레이트 플러시"),
		ROYAL_FLUSH("로열 플러시");

		private final String label;

		Category(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}
	}

	public StandardHand {
		cards = List.copyOf(cards);
	}

	/** A=14, K=13 … 2=2. */
	public static int value(Rank rank) {
		return rank == Rank.ACE ? 14 : rank.ordinal() + 1;
	}

	/** 5~7장에서 가장 좋은 5장. */
	public static StandardHand best(List<Card> cards) {
		if (cards.size() < 5 || cards.size() > 7) {
			throw new IllegalArgumentException("cards: " + cards.size());
		}
		StandardHand best = null;
		int n = cards.size();
		// 7장이면 뺄 두 장(또는 6장이면 한 장)을 고르는 방식으로 5장 조합을 모두 본다.
		for (int a = 0; a < n; a++) {
			for (int b = a + 1; b < n; b++) {
				for (int c = b + 1; c < n; c++) {
					for (int d = c + 1; d < n; d++) {
						for (int e = d + 1; e < n; e++) {
							StandardHand hand = evaluate5(List.of(cards.get(a), cards.get(b), cards.get(c), cards.get(d),
									cards.get(e)));
							if (best == null || hand.score > best.score) {
								best = hand;
							}
						}
					}
				}
			}
		}
		return best;
	}

	/** 정확히 5장의 족보. */
	public static StandardHand evaluate5(List<Card> five) {
		if (five.size() != 5) {
			throw new IllegalArgumentException("cards: " + five.size());
		}
		List<Card> sorted = new ArrayList<>(five);
		sorted.sort(Comparator.comparingInt((Card card) -> value(card.rank())).reversed());
		int[] counts = new int[15];
		for (Card card : sorted) {
			counts[value(card.rank())]++;
		}
		boolean flush = sorted.stream().map(Card::suit).distinct().count() == 1;
		int straightHigh = straightHigh(counts);

		// 비교 순서: 같은 숫자가 많은 묶음 먼저, 묶음 크기가 같으면 높은 숫자 먼저.
		List<Integer> order = new ArrayList<>();
		for (int size = 4; size >= 1; size--) {
			for (int v = 14; v >= 2; v--) {
				if (counts[v] == size) {
					for (int i = 0; i < size; i++) {
						order.add(v);
					}
				}
			}
		}
		Category category;
		if (straightHigh > 0 && flush) {
			category = straightHigh == 14 ? Category.ROYAL_FLUSH : Category.STRAIGHT_FLUSH;
		} else if (counts[order.get(0)] == 4) {
			category = Category.FOUR_OF_A_KIND;
		} else if (counts[order.get(0)] == 3 && counts[order.get(3)] == 2) {
			category = Category.FULL_HOUSE;
		} else if (flush) {
			category = Category.FLUSH;
		} else if (straightHigh > 0) {
			category = Category.STRAIGHT;
		} else if (counts[order.get(0)] == 3) {
			category = Category.THREE_OF_A_KIND;
		} else if (counts[order.get(0)] == 2 && counts[order.get(2)] == 2) {
			category = Category.TWO_PAIR;
		} else if (counts[order.get(0)] == 2) {
			category = Category.ONE_PAIR;
		} else {
			category = Category.HIGH_CARD;
		}
		if (straightHigh > 0) {
			// 스트레이트는 가장 높은 카드 하나로만 비교한다(휠은 5).
			order = List.of(straightHigh, straightHigh - 1, straightHigh - 2, straightHigh - 3, straightHigh - 4);
		}
		long score = category.ordinal();
		for (int v : order) {
			score = score * 16 + v;
		}
		return new StandardHand(category, sorted, score);
	}

	/** 5장이 스트레이트면 가장 높은 카드 값(휠 A-2-3-4-5는 5), 아니면 0. */
	private static int straightHigh(int[] counts) {
		for (int high = 14; high >= 5; high--) {
			boolean run = true;
			for (int v = high; v > high - 5; v--) {
				int at = v == 1 ? 14 : v;
				if (counts[at] != 1) {
					run = false;
					break;
				}
			}
			if (run) {
				return high;
			}
		}
		return 0;
	}

	@Override
	public int compareTo(StandardHand other) {
		return Long.compare(score, other.score);
	}
}
