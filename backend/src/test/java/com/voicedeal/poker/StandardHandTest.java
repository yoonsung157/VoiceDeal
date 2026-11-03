package com.voicedeal.poker;

import static com.voicedeal.poker.TestCards.cards;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;
import com.voicedeal.poker.StandardHand.Category;

class StandardHandTest {

	private static StandardHand best(String text) {
		return StandardHand.best(cards(text));
	}

	/** 52장에서 5장을 고르는 2,598,960가지 전체의 족보 수가 알려진 값과 같다. */
	@Test
	void everyFiveCardHandHasTheKnownCategoryCounts() {
		List<Card> deck = new ArrayList<>();
		for (Suit suit : Suit.values()) {
			for (Rank rank : Rank.values()) {
				deck.add(new Card(suit, rank));
			}
		}
		Map<Category, Integer> counts = new EnumMap<>(Category.class);
		for (int a = 0; a < 52; a++) {
			for (int b = a + 1; b < 52; b++) {
				for (int c = b + 1; c < 52; c++) {
					for (int d = c + 1; d < 52; d++) {
						for (int e = d + 1; e < 52; e++) {
							Category category = StandardHand.evaluate5(
									List.of(deck.get(a), deck.get(b), deck.get(c), deck.get(d), deck.get(e))).category();
							counts.merge(category, 1, Integer::sum);
						}
					}
				}
			}
		}
		assertThat(counts).containsExactlyInAnyOrderEntriesOf(Map.of(Category.ROYAL_FLUSH, 4, Category.STRAIGHT_FLUSH, 36,
				Category.FOUR_OF_A_KIND, 624, Category.FULL_HOUSE, 3_744, Category.FLUSH, 5_108, Category.STRAIGHT, 10_200,
				Category.THREE_OF_A_KIND, 54_912, Category.TWO_PAIR, 123_552, Category.ONE_PAIR, 1_098_240,
				Category.HIGH_CARD, 1_302_540));
	}

	@Test
	void picksTheBestFiveOfSeven() {
		assertThat(best("AS KS QS JS 10S 2H 3D").category()).isEqualTo(Category.ROYAL_FLUSH);
		assertThat(best("9H 9D 9S 4C 4D 2H 3D").category()).isEqualTo(Category.FULL_HOUSE);
		assertThat(best("AH 2D 3S 4C 5H KD KS").category()).isEqualTo(Category.STRAIGHT);
		assertThat(best("2H 7H 9H JH KH AD AS").category()).isEqualTo(Category.FLUSH);
	}

	@Test
	void comparesKickersAndSplitsExactTies() {
		// 같은 원페어면 키커로 가린다.
		assertThat(best("AS AD KH 7C 4D 3S 2H")).isGreaterThan(best("AH AC QH 7D 4C 3D 2C"));
		// 보드가 가장 좋은 패면(같은 다섯 장) 무늬와 상관없이 비긴다.
		assertThat(best("2C 3D AS KS QS JS 10S").compareTo(best("4H 5H AS KS QS JS 10S"))).isZero();
		assertThat(best("KH QD 9S 9C 5H 5D 2C").compareTo(best("KS QC 9H 9D 5S 5C 2D"))).isZero();
		// 휠(A-2-3-4-5)은 가장 낮은 스트레이트다.
		assertThat(best("AH 2D 3S 4C 5H 9D 10S")).isLessThan(best("2H 3D 4S 5C 6H 9C 10D"));
		// 투페어는 높은 페어, 낮은 페어, 키커 순.
		assertThat(best("KH KD 3S 3C AH 8D 7S")).isGreaterThan(best("KS KC 2S 2C AD 8H 7C"));
		// 풀하우스는 트리플 숫자가 먼저다.
		assertThat(best("3H 3D 3S AC AD 7H 8C")).isLessThan(best("4H 4D 4S 2C 2D 7S 8D"));
	}
}
