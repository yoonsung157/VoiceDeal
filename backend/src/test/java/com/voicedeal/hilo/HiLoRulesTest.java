package com.voicedeal.hilo;

import static com.voicedeal.poker.TestCards.cards;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardStack;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;
import com.voicedeal.sevenpoker.PokerHand;
import com.voicedeal.sevenpoker.SevenPokerAction;

class HiLoRulesTest {

	@Test
	void lowHandUsesFiveDistinctRanksAceLowIgnoringSuitsAndStraights() {
		assertThat(LowHand.best(cards("AS 2S 3S 4S 5S KD KH")).orElseThrow().label()).isEqualTo("골프(A-5 로우)");
		assertThat(LowHand.best(cards("AC 2D 3H 4S 6C 7D 10H")).orElseThrow().values()).containsExactly(6, 4, 3, 2, 1);
		assertThat(LowHand.best(cards("KS KH QC JD 9S 9H 8C")).orElseThrow().label()).isEqualTo("K 로우");
		assertThat(LowHand.best(cards("2C 2D 3H 3S 4C 4D 5H"))).isEmpty();
		// 높은 숫자부터 비교해 낮은 쪽이 좋다: 6-5-4-3-2가 7-4-3-2-A를 이긴다.
		LowHand six = LowHand.best(cards("2C 3D 4H 5S 6C KD KH")).orElseThrow();
		LowHand seven = LowHand.best(cards("AC 2D 3H 4S 7C KD KH")).orElseThrow();
		assertThat(six).isGreaterThan(seven);
		assertThat(six.compareTo(LowHand.best(cards("2D 3C 4S 5H 6D QC QD")).orElseThrow())).isZero();
	}

	private static PokerHand high(String text) {
		return PokerHand.evaluate(cards(text));
	}

	private static LowHand low(String text) {
		return LowHand.best(cards(text)).orElse(null);
	}

	@Test
	void potSplitsHalfHighHalfLowAndTiedLowsShare() {
		long[] paid = { 1_000, 1_000, 1_000 };
		PokerHand[] highs = { high("KS KH QC JD 9S 9H 8C"), high("AC 2D 3H 4S 6C 7D 10H"), high("AD 2C 3S 4H 6D 7C JH") };
		LowHand[] lows = { low("KS KH QC JD 9S 9H 8C"), low("AC 2D 3H 4S 6C 7D 10H"), low("AD 2C 3S 4H 6D 7C JH") };
		Declaration[] declared = { Declaration.HIGH, Declaration.LOW, Declaration.LOW };
		HiLoSettlement s = HiLoSettlement.settle(paid, highs, lows, declared);
		// 팟 3,000 수수료 150 → 2,850: 하이 1,425, 로우 1,425를 둘이 712·713(남는 1칩은 앞 좌석).
		assertThat(s.pots().get(0).shares()).extracting("seat", "side", "amount").containsExactly(
				tuple(0, "HIGH", 1_425L), tuple(1, "LOW", 713L), tuple(2, "LOW", 712L));
		assertThat(s.totalPayout() + s.fee()).isEqualTo(3_000);
	}

	@Test
	void swingMustWinBothAndMissingSideGivesWholePot() {
		long[] paid = { 500, 500 };
		PokerHand[] highs = { high("KS KH QC JD 9S 9H 8C"), high("AC 2D 3H 4S 6C 7D 10H") };
		LowHand[] lows = { low("KS KH QC JD 9S 9H 8C"), low("AC 2D 3H 4S 6C 7D 10H") };
		// 1번이 스윙했지만 하이를 못 이겨 실패 → 하이 선언자 0번이 전부(950).
		var failed = HiLoSettlement.settle(paid, highs, lows, new Declaration[] { Declaration.HIGH, Declaration.SWING });
		assertThat(failed.payouts()).containsExactly(950L, 0L);
		// 0번이 로우를 고르면 1번 스윙은 하이(혼자)·로우(6 로우가 K 로우보다 좋음)를 모두 이겨 전부.
		var swing = HiLoSettlement.settle(paid, highs, lows, new Declaration[] { Declaration.LOW, Declaration.SWING });
		assertThat(swing.payouts()).containsExactly(0L, 950L);
		assertThat(swing.pots().get(0).shares()).extracting("side").containsExactly("ALL");
		// 둘 다 하이면 로우 쪽이 없으니 하이 승자가 전부.
		var bothHigh = HiLoSettlement.settle(paid, highs, lows, new Declaration[] { Declaration.HIGH, Declaration.HIGH });
		assertThat(bothHigh.payouts()).containsExactly(950L, 0L);
		// 선언 없이 혼자 남으면 전부.
		var lone = HiLoSettlement.settle(new long[] { 500, 100 }, new PokerHand[] { highs[0], null },
				new LowHand[] { lows[0], null }, new Declaration[] { null, null });
		assertThat(lone.payouts()).containsExactly(400L + 190, 0L);
	}

	/** 앞에 적은 카드 뒤에 나머지 카드를 이어 붙인 덱. */
	private static CardStack deck(String top) {
		List<Card> list = new ArrayList<>(cards(top));
		for (Suit suit : Suit.values()) {
			for (Rank rank : Rank.values()) {
				Card card = new Card(suit, rank);
				if (!list.contains(card)) {
					list.add(card);
				}
			}
		}
		return new CardStack(list);
	}

	/** 0번: KS KH QC 2C(2C 버림·QC 공개) → JD 9S 9H 8C, 1번: AC 2D 3H KD(KD 버림·3H 공개) → 4S 6C 7D 10H. */
	static final String DECK = "KS AC KH 2D QC 3H 2C KD JD 4S 9S 6C 9H 7D 8C 10H";

	@Test
	void checkingDownEndsInSimultaneousDeclarationThenSplitsThePot() {
		CardStack d = deck(DECK);
		HiLoRound r = HiLoRound.deal(List.of(10_000L, 10_000L), d);
		r.choose(0, 3, 2, d);
		r.choose(1, 3, 2, d);
		while (r.phase() == HiLoRound.Phase.BETTING) {
			r.act(r.actor(), SevenPokerAction.CHECK, d);
		}
		assertThat(r.phase()).isEqualTo(HiLoRound.Phase.DECLARE);
		assertThat(r.street()).isEqualTo(7);
		assertThat(r.lowOf(1).label()).isEqualTo("6 로우");
		r.declare(0, Declaration.HIGH);
		assertThat(r.phase()).isEqualTo(HiLoRound.Phase.DECLARE);
		r.declare(1, Declaration.LOW);
		assertThat(r.phase()).isEqualTo(HiLoRound.Phase.SETTLED);
		assertThat(r.settlement().payouts()).containsExactly(95L, 95L);
		assertThat(r.stack(0)).isEqualTo(9_995);
	}

	@Test
	void declareTimeoutCountsAsHighAndLowNeedsALowHand() {
		CardStack d = deck("2C 3C 2D 3D 2H 3H 4C 4D 2S 4S 5C 5D 6C 6D 7C 8D");
		HiLoRound r = HiLoRound.deal(List.of(10_000L, 10_000L), d);
		r.choose(0, 3, 2, d);
		r.choose(1, 3, 2, d);
		while (r.phase() == HiLoRound.Phase.BETTING) {
			r.act(r.actor(), SevenPokerAction.CHECK, d);
		}
		// 0번 2C 2D 2H 2S 5C 6C 7C: 숫자 2·5·6·7뿐이라 로우가 없다.
		assertThat(r.lowOf(0)).isNull();
		assertThatThrownBy(() -> r.declare(0, Declaration.LOW)).isInstanceOf(IllegalArgumentException.class);
		r.declare(1, Declaration.LOW);
		r.timeoutDeclare();
		assertThat(r.declaration(0)).isEqualTo(Declaration.HIGH);
		assertThat(r.phase()).isEqualTo(HiLoRound.Phase.SETTLED);
	}

	@Test
	void foldWinSkipsDeclaration() {
		CardStack d = deck(DECK);
		HiLoRound r = HiLoRound.deal(List.of(10_000L, 10_000L), d);
		r.choose(0, 3, 2, d);
		r.choose(1, 3, 2, d);
		r.act(r.actor(), SevenPokerAction.DIE, d);
		assertThat(r.phase()).isEqualTo(HiLoRound.Phase.SETTLED);
		assertThat(r.showdown()).isFalse();
		assertThat(r.settlement().pots().get(0).shares()).extracting("side").containsExactly("ALL");
	}
}
