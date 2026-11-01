package com.voicedeal.sevenpoker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;

class PokerHandTest {

	private static PokerHand hand(String cards) {
		return PokerHand.evaluate(Cards.list(cards));
	}

	private static String formed(PokerHand hand) {
		return String.join(" ", hand.cards().stream().map(PokerHandTest::text).toList());
	}

	private static String text(Card card) {
		String rank = switch (card.rank()) {
			case ACE -> "A";
			case JACK -> "J";
			case QUEEN -> "Q";
			case KING -> "K";
			default -> String.valueOf(card.rank().value());
		};
		return rank + Character.toLowerCase(card.suit().name().charAt(0));
	}

	// --- 족보 판정(7장 중 최고 5장) ---

	@ParameterizedTest(name = "{1}: {0}")
	@CsvSource({
			"As Ks Qs Js 10s 2d 3c, ROYAL_STRAIGHT_FLUSH",
			"Ah 2h 3h 4h 5h Kd Kc, BACK_STRAIGHT_FLUSH",
			"9c 8c 7c 6c 5c Ad As, STRAIGHT_FLUSH",
			"7s 7d 7h 7c Ks Kd 2c, FOUR_CARD",
			"Ks Kd Kh 4s 4c 9d 2c, FULL_HOUSE",
			"Ks 9s 7s 4s 2s Ad Ac, FLUSH",
			"Ad Ks Qh Jc 10s 3d 3c, MOUNTAIN",
			"As 2d 3h 4c 5s 9d 9c, BACK_STRAIGHT",
			"9d 8s 7h 6c 5s 2d 2c, STRAIGHT",
			"8s 8d 8h Kc 2s 4d 6c, TRIPLE",
			"Js Jd 5h 5c 2s 9d Kc, TWO_PAIR",
			"9s 9d 2h 4c 6s Jd Kc, ONE_PAIR",
			"As 9d 2h 4c 6s Jd Kc, TOP",
	})
	void categoryFromSevenCards(String cards, HandCategory expected) {
		assertThat(hand(cards).category()).isEqualTo(expected);
	}

	@Test
	void categoriesRankFromRoyalDownToTop() {
		List<PokerHand> descending = List.of(
				hand("As Ks Qs Js 10s 2d 3c"), hand("Ah 2h 3h 4h 5h Kd Kc"), hand("9c 8c 7c 6c 5c Ad As"),
				hand("7s 7d 7h 7c Ks Kd 2c"), hand("Ks Kd Kh 4s 4c 9d 2c"), hand("Ks 9s 7s 4s 2s Ad Ac"),
				hand("Ad Ks Qh Jc 10s 3d 3c"), hand("As 2d 3h 4c 5s 9d 9c"), hand("9d 8s 7h 6c 5s 2d 2c"),
				hand("8s 8d 8h Kc 2s 4d 6c"), hand("Js Jd 5h 5c 2s 9d Kc"), hand("9s 9d 2h 4c 6s Jd Kc"),
				hand("As 9d 2h 4c 6s Jd Kc"));
		for (int i = 1; i < descending.size(); i++) {
			assertThat(descending.get(i - 1)).isGreaterThan(descending.get(i));
		}
		assertThat(HandCategory.MOUNTAIN.label()).isEqualTo("마운틴");
	}

	@Test
	void picksBestFiveOutOfSeven() {
		// 스트레이트(9~5)와 플러시(하트)가 함께 있으면 플러시
		assertThat(hand("9h 8s 7h 6c 5h 2h Kh").category()).isEqualTo(HandCategory.FLUSH);
		// 트리플 두 개면 높은 트리플 + 낮은 트리플의 두 장으로 풀하우스
		PokerHand full = hand("Ks Kd Kh 4s 4c 4d 2c");
		assertThat(full.category()).isEqualTo(HandCategory.FULL_HOUSE);
		assertThat(formed(full)).isEqualTo("Ks Kd Kh 4s 4d");
		// 투페어가 세 개면 높은 두 페어
		assertThat(formed(hand("Js Jd 5h 5c 9s 9d Kc"))).isEqualTo("Js Jd 9s 9d");
		// 6장 스트레이트에서는 높은 쪽 5장
		assertThat(formed(hand("10s 9d 8h 7c 6s 5d 2c"))).startsWith("10s");
	}

	@Test
	void sixCardsAlsoPickBestFive() {
		assertThat(hand("Ah 2h 3h 4h 5h Kd").category()).isEqualTo(HandCategory.BACK_STRAIGHT_FLUSH);
	}

	// --- 같은 족보끼리 ---

	@Test
	void sameCategoryComparesNumbersInOrder() {
		assertThat(hand("Ks Kd 2h 4c 6s")).isGreaterThan(hand("Qs Qd Ah 4c 6s"));
		assertThat(hand("Js Jd 9h 9c 2s")).isGreaterThan(hand("Jh Jc 8h 8c As"));
		assertThat(hand("Ks Kd Kh 2s 2c")).isGreaterThan(hand("Qs Qd Qh As Ac"));
		assertThat(hand("Ks 9s 7s 4s 3s")).isGreaterThan(hand("Kd 9d 7d 4d 2d"));
		assertThat(hand("10s 9d 8h 7c 6s")).isGreaterThan(hand("9s 8d 7h 6c 5c"));
	}

	@Test
	void sameNumbersAreDecidedBySuitSpadeDiamondHeartClub() {
		assertThat(hand("9s 9c 2h 4c 6d")).isGreaterThan(hand("9d 9h 2s 4d 6s"));
		assertThat(hand("9h 9s 2s 4d 6s")).isGreaterThan(hand("9d 9c 2h 4c 6d"));
		assertThat(hand("Ad 3c")).isGreaterThan(hand("Ah 3s"));
		assertThat(hand("Ad 3c")).isLessThan(hand("As 2c"));
	}

	@Test
	void kickersAreNotCompared() {
		// 9 원페어끼리는 키커 A가 있어도 9 중 높은 무늬(♠)가 이긴다
		assertThat(hand("9s 9c 2h 3c 4d 5d 7h")).isGreaterThan(hand("9d 9h Ac Kc Qd Jd 7d"));
	}

	@Test
	void straightsCompareTopCardSuit() {
		assertThat(hand("As Kc Qc Jc 10h")).isGreaterThan(hand("Ad Ks Qs Js 10s"));
		assertThat(hand("As 2c 3c 4c 5h")).isGreaterThan(hand("Ad 2s 3s 4s 5c"));
	}

	@Test
	void openCardsWithFewerThanFiveAreJudged() {
		assertThat(hand("Ks").category()).isEqualTo(HandCategory.TOP);
		assertThat(hand("4s 4d 2c").category()).isEqualTo(HandCategory.ONE_PAIR);
		assertThat(hand("4s 4d 4c 2c").category()).isEqualTo(HandCategory.TRIPLE);
		assertThat(hand("4s 4d 2c 2s").category()).isEqualTo(HandCategory.TWO_PAIR);
		assertThat(hand("4s 4d 2c")).isGreaterThan(hand("As Kd Qc"));
		assertThat(hand("As 5d")).isGreaterThan(hand("Ah Kd"));
	}

	@Test
	void distinctHandsFromOneDeckNeverTie() {
		Random random = new Random(7);
		List<Card> deck = new ArrayList<>();
		for (Suit suit : Suit.values()) {
			for (Rank rank : Rank.values()) {
				deck.add(new Card(suit, rank));
			}
		}
		for (int i = 0; i < 2_000; i++) {
			Collections.shuffle(deck, random);
			PokerHand a = PokerHand.evaluate(deck.subList(0, 7));
			PokerHand b = PokerHand.evaluate(deck.subList(7, 14));
			assertThat(a.compareTo(b)).isNotZero();
			assertThat(Integer.signum(a.compareTo(b))).isEqualTo(-Integer.signum(b.compareTo(a)));
		}
	}

	@Test
	void rejectsEmptyOrTooManyCards() {
		assertThatThrownBy(() -> PokerHand.evaluate(List.of())).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> hand("2s 3s 4s 5s 6s 7s 8s 9s")).isInstanceOf(IllegalArgumentException.class);
	}
}
