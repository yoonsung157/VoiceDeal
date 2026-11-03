package com.voicedeal.holdem;

import static com.voicedeal.poker.TestCards.cards;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardStack;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;
import com.voicedeal.holdem.HoldemRound.Phase;

class HoldemRoundTest {

	/** 앞에 적은 카드 뒤에 나머지 카드를 이어 붙인 덱(카드가 모자라지 않게). */
	private static CardStack deck(String top) {
		List<Card> cards = new ArrayList<>(cards(top));
		for (Suit suit : Suit.values()) {
			for (Rank rank : Rank.values()) {
				Card card = new Card(suit, rank);
				if (!cards.contains(card)) {
					cards.add(card);
				}
			}
		}
		return new CardStack(cards);
	}

	@Test
	void headsUpButtonPostsSmallBlindAndActsFirstPreflopThenLastAfterTheFlop() {
		// 홀 카드는 스몰 블라인드(버튼)부터 한 장씩: 버튼 AS, BB KD, 버튼 AH, BB KC. 보드 2C 7D 9H 3S 4D.
		CardStack d = deck("AS KD AH KC 2C 7D 9H 3S 4D");
		HoldemRound r = HoldemRound.deal(List.of(1_000L, 1_000L), 0, d);
		assertThat(r.smallBlind()).isZero();
		assertThat(r.bigBlind()).isEqualTo(1);
		assertThat(r.stack(0)).isEqualTo(950);
		assertThat(r.stack(1)).isEqualTo(900);
		assertThat(r.actor()).isZero();
		assertThat(r.allowedActions(0)).contains(HoldemAction.CALL, HoldemAction.RAISE, HoldemAction.ALL_IN,
				HoldemAction.FOLD);
		assertThat(r.amountFor(0, HoldemAction.CALL)).isEqualTo(50);

		r.act(0, HoldemAction.CALL, 0, d);
		// 빅 블라인드는 아무도 올리지 않았으니 체크하거나 올릴 수 있다(옵션).
		assertThat(r.actor()).isEqualTo(1);
		assertThat(r.allowedActions(1)).contains(HoldemAction.CHECK, HoldemAction.RAISE);
		r.act(1, HoldemAction.CHECK, 0, d);
		assertThat(r.street()).isEqualTo(1);
		assertThat(r.board()).isEqualTo(cards("2C 7D 9H"));
		assertThat(r.actor()).isEqualTo(1);

		r.act(1, HoldemAction.CHECK, 0, d);
		r.act(0, HoldemAction.CHECK, 0, d);
		r.act(1, HoldemAction.CHECK, 0, d);
		r.act(0, HoldemAction.CHECK, 0, d);
		r.act(1, HoldemAction.CHECK, 0, d);
		r.act(0, HoldemAction.CHECK, 0, d);
		assertThat(r.phase()).isEqualTo(Phase.SETTLED);
		assertThat(r.showdown()).isTrue();
		// 에이스 원페어가 이긴다. 팟 200에서 수수료 10.
		assertThat(r.settlement().payouts()).containsExactly(190L, 0L);
		assertThat(r.stack(0)).isEqualTo(1_090);
		assertThat(r.stack(1)).isEqualTo(900);
		assertThat(r.holeCardsFor(1, 0)).isEqualTo(cards("AS AH"));
	}

	@Test
	void threeHandedRaiseReopensActionAndFoldWinnerGetsUncalledBetBack() {
		// 버튼 0, SB 1, BB 2, 프리플롭 첫 행동은 버튼(0).
		CardStack d = deck("2C 3D 4H 5S 6C 7D");
		HoldemRound r = HoldemRound.deal(List.of(2_000L, 2_000L, 2_000L), 0, d);
		assertThat(r.smallBlind()).isEqualTo(1);
		assertThat(r.bigBlind()).isEqualTo(2);
		assertThat(r.actor()).isZero();
		assertThat(r.minRaiseTo()).isEqualTo(200);
		assertThat(r.validRaise(0, 150)).isFalse();
		assertThat(r.validRaise(0, 250)).isTrue();
		assertThat(r.validRaise(0, 275)).isFalse();

		r.act(0, HoldemAction.RAISE, 300, d);
		assertThat(r.currentBet()).isEqualTo(300);
		// 다음 레이즈는 300 + 200(마지막 레이즈 크기) 이상.
		assertThat(r.minRaiseTo()).isEqualTo(500);
		r.act(1, HoldemAction.FOLD, 0, d);
		r.act(2, HoldemAction.RAISE, 800, d);
		assertThat(r.actor()).isZero();
		assertThat(r.minRaiseTo()).isEqualTo(1_300);
		r.act(0, HoldemAction.FOLD, 0, d);

		assertThat(r.phase()).isEqualTo(Phase.SETTLED);
		assertThat(r.showdown()).isFalse();
		// BB가 올린 800 중 상대가 낸 300보다 많은 500은 돌려받고, 팟 650(300 + 50 + 300)에서 수수료 32.
		assertThat(r.settlement().returned()).containsExactly(0L, 0L, 500L);
		assertThat(r.settlement().payouts()).containsExactly(0L, 0L, 500L + 650 - 32);
		assertThat(r.stack(2)).isEqualTo(2_000 - 800 + 500 + 618);
		assertThat(r.holeCardsFor(0, 2)).isEmpty();
	}

	@Test
	void allInRunsOutTheBoardAndSplitsTiedPotsWithSidePot() {
		// 버튼 0(1,000), SB 1(300), BB 2(1,000). 보드가 로열 플러시라 남은 셋이 모두 같다.
		CardStack d = deck("2C 2D 3C 3D 4C 4D AS KS QS JS 10S");
		HoldemRound r = HoldemRound.deal(List.of(1_000L, 300L, 1_000L), 0, d);
		r.act(0, HoldemAction.ALL_IN, 0, d);
		r.act(1, HoldemAction.CALL, 0, d);
		assertThat(r.stack(1)).isZero();
		r.act(2, HoldemAction.CALL, 0, d);

		assertThat(r.phase()).isEqualTo(Phase.SETTLED);
		assertThat(r.board()).hasSize(5);
		HoldemPots pots = r.settlement();
		assertThat(pots.pots()).hasSize(2);
		// 메인 팟 900(셋 300씩) 수수료 45 → 855를 셋이 285씩, 사이드 팟 1,400 수수료 70 → 1,330을 둘이 665씩.
		assertThat(pots.pots().get(0).winners()).containsExactly(1, 2, 0);
		assertThat(pots.pots().get(0).shares()).containsExactly(285L, 285L, 285L);
		assertThat(pots.pots().get(1).winners()).containsExactly(2, 0);
		assertThat(pots.pots().get(1).shares()).containsExactly(665L, 665L);
		assertThat(pots.totalPayout() + pots.fee()).isEqualTo(2_300);
	}

	@Test
	void oddChipGoesToTheFirstWinnerLeftOfTheButton() {
		long[] paid = { 150, 150, 0 };
		var hand = com.voicedeal.poker.StandardHand.best(cards("AS KS QS JS 10S 2C 3D"));
		HoldemPots pots = HoldemPots.settle(paid, new com.voicedeal.poker.StandardHand[] { hand, hand, null }, 0);
		// 팟 300, 수수료 15, 285를 둘이 나누면 1칩이 남아 버튼 왼쪽(좌석 1)이 143을 받는다.
		assertThat(pots.pots().get(0).winners()).containsExactly(1, 0);
		assertThat(pots.pots().get(0).shares()).containsExactly(143L, 142L);
	}

	@Test
	void shortBigBlindAllInStillLetsOthersAct() {
		// 둘이서 BB가 60칩뿐이라 블라인드로 올인. 버튼(SB)은 콜하거나 폴드해야 한다.
		CardStack d = deck("2C 3D 4H 5S");
		HoldemRound r = HoldemRound.deal(List.of(1_000L, 60L), 0, d);
		assertThat(r.stack(1)).isZero();
		assertThat(r.actor()).isZero();
		assertThat(r.amountFor(0, HoldemAction.CALL)).isEqualTo(50);
		r.act(0, HoldemAction.CALL, 0, d);
		assertThat(r.phase()).isEqualTo(Phase.SETTLED);
		// 버튼이 낸 100 중 BB의 60을 넘는 40은 돌려받는다.
		assertThat(r.settlement().returned()).containsExactly(40L, 0L);
	}

	@Test
	void timeoutChecksWhenFreeAndFoldsWhenFacingABet() {
		CardStack d = deck("2C 3D 4H 5S 6C 7D 8H");
		HoldemRound r = HoldemRound.deal(List.of(1_000L, 1_000L), 0, d);
		r.timeout(d);
		assertThat(r.phase()).isEqualTo(Phase.SETTLED);
		assertThat(r.folded(0)).isTrue();

		CardStack d2 = deck("2C 3D 4H 5S 6C 7D 8H");
		HoldemRound r2 = HoldemRound.deal(List.of(1_000L, 1_000L), 0, d2);
		r2.act(0, HoldemAction.CALL, 0, d2);
		r2.timeout(d2);
		assertThat(r2.street()).isEqualTo(1);
		assertThat(r2.folded(1)).isFalse();
	}

	@Test
	void stateRoundTripsAndRejectsBadMoves() {
		CardStack d = deck("2C 3D 4H 5S 6C 7D 8H");
		HoldemRound r = HoldemRound.deal(List.of(1_000L, 1_000L, 1_000L), 2, d);
		HoldemRound restored = HoldemRound.restore(r.state());
		assertThat(restored.actor()).isEqualTo(r.actor());
		assertThat(restored.pot()).isEqualTo(150);
		assertThatThrownBy(() -> restored.act((restored.actor() + 1) % 3, HoldemAction.CALL, 0, d))
				.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> restored.act(restored.actor(), HoldemAction.RAISE, 150, d))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> HoldemRound.deal(List.of(1_000L), 0, d)).isInstanceOf(IllegalArgumentException.class);
	}
}
