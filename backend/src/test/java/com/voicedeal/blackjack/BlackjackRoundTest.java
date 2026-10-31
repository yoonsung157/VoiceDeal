package com.voicedeal.blackjack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.voicedeal.blackjack.BlackjackRound.Phase;
import com.voicedeal.blackjack.BlackjackSettlement.HandResult;
import com.voicedeal.card.ShuffledShoe;

/** 카드는 플레이어 → 딜러 업카드 → 플레이어 → 딜러 홀카드 → 이후 받는 순서로 적는다. */
class BlackjackRoundTest {

	private static List<HandResult> results(BlackjackRound round) {
		assertThat(round.phase()).isEqualTo(Phase.SETTLED);
		return round.settlement().hands();
	}

	private static HandResult only(BlackjackRound round) {
		assertThat(results(round)).hasSize(1);
		return results(round).get(0);
	}

	// --- 기본 승패 ---

	@Test
	void sameTotalPushesAndReturnsStake() {
		Deck deck = new Deck("10 9 7 8");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.stand(deck);

		assertThat(only(round)).isEqualTo(new HandResult(100, HandOutcome.PUSH, 100));
	}

	@Test
	void higherTotalWinsEvenMoney() {
		Deck deck = new Deck("10 9 9 8");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.stand(deck);

		assertThat(only(round)).isEqualTo(new HandResult(100, HandOutcome.WIN, 200));
	}

	@Test
	void lowerTotalLoses() {
		Deck deck = new Deck("10 10 7 9");
		BlackjackRound round = BlackjackRound.deal(500, deck);
		round.stand(deck);

		assertThat(only(round)).isEqualTo(new HandResult(500, HandOutcome.LOSE, 0));
	}

	@Test
	void dealerBustPaysStandingHand() {
		Deck deck = new Deck("10 6 2 10 9");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.stand(deck);

		assertThat(round.visibleDealerCards()).hasSize(3);
		assertThat(only(round).outcome()).isEqualTo(HandOutcome.WIN);
	}

	// --- 블랙잭과 피크 ---

	@Test
	void playerBlackjackPaysThreeToTwoWithoutDealerDrawing() {
		Deck deck = new Deck("A 9 K 7");
		BlackjackRound round = BlackjackRound.deal(100, deck);

		assertThat(only(round)).isEqualTo(new HandResult(100, HandOutcome.BLACKJACK, 250));
		assertThat(round.holeRevealed()).isTrue();
		assertThat(round.visibleDealerCards()).hasSize(2);
		assertThat(deck.remaining()).isZero();
	}

	@Test
	void blackjackOnMaxStakeIsWholeChips() {
		Deck deck = new Deck("A 9 K 7");

		assertThat(only(BlackjackRound.deal(10_000, deck)).payout()).isEqualTo(25_000);
	}

	@Test
	void peekEndsRoundWhenTenShowsDealerBlackjack() {
		Deck deck = new Deck("9 K 9 A");
		BlackjackRound round = BlackjackRound.deal(100, deck);

		assertThat(only(round)).isEqualTo(new HandResult(100, HandOutcome.LOSE, 0));
		assertThat(round.allowedActions()).isEmpty();
		assertThat(round.holeRevealed()).isTrue();
	}

	@Test
	void bothBlackjackPushes() {
		Deck deck = new Deck("A K K A");

		assertThat(only(BlackjackRound.deal(100, deck))).isEqualTo(new HandResult(100, HandOutcome.PUSH, 100));
	}

	@Test
	void peekWithoutDealerBlackjackContinuesWithHoleHidden() {
		Deck deck = new Deck("10 K 6 9");
		BlackjackRound round = BlackjackRound.deal(100, deck);

		assertThat(round.phase()).isEqualTo(Phase.PLAYER_TURN);
		assertThat(round.holeRevealed()).isFalse();
		assertThat(round.visibleDealerCards()).containsExactly(Deck.card("K"));
	}

	// --- 보험 ---

	@Test
	void aceUpCardAsksInsuranceBeforePeek() {
		Deck deck = new Deck("9 A 9 K");
		BlackjackRound round = BlackjackRound.deal(200, deck);

		assertThat(round.phase()).isEqualTo(Phase.INSURANCE);
		assertThat(round.allowedActions()).containsExactlyInAnyOrder(BlackjackAction.INSURE,
				BlackjackAction.DECLINE_INSURANCE);
		assertThat(round.visibleDealerCards()).containsExactly(Deck.card("A"));
		assertThatThrownBy(() -> round.hit(deck)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void insurancePaysTwoToOneOnDealerBlackjack() {
		Deck deck = new Deck("9 A 9 K");
		BlackjackRound round = BlackjackRound.deal(200, deck);
		round.insure(true);

		BlackjackSettlement settlement = round.settlement();
		assertThat(only(round)).isEqualTo(new HandResult(200, HandOutcome.LOSE, 0));
		assertThat(settlement.insuranceStake()).isEqualTo(100);
		assertThat(settlement.insurancePayout()).isEqualTo(300);
		assertThat(settlement.totalStake()).isEqualTo(300);
		assertThat(settlement.totalPayout()).isEqualTo(300);
	}

	@Test
	void insuranceIsExactlyHalfAndLostWithoutDealerBlackjack() {
		Deck deck = new Deck("10 A 9 7");
		BlackjackRound round = BlackjackRound.deal(300, deck);
		round.insure(true);

		assertThat(round.phase()).isEqualTo(Phase.PLAYER_TURN);
		assertThat(round.insuranceStake()).isEqualTo(150);
		round.stand(deck);

		BlackjackSettlement settlement = round.settlement();
		assertThat(only(round)).isEqualTo(new HandResult(300, HandOutcome.WIN, 600));
		assertThat(settlement.insurancePayout()).isZero();
		assertThat(settlement.totalStake()).isEqualTo(450);
		assertThat(settlement.totalPayout()).isEqualTo(600);
	}

	@Test
	void declinedInsuranceStillLosesToDealerBlackjack() {
		Deck deck = new Deck("9 A 9 K");
		BlackjackRound round = BlackjackRound.deal(200, deck);
		round.insure(false);

		assertThat(round.settlement().insuranceStake()).isZero();
		assertThat(round.settlement().totalPayout()).isZero();
	}

	@Test
	void playerBlackjackAgainstAceIsPaidAfterInsuranceDecision() {
		Deck deck = new Deck("A A K 6");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		assertThat(round.phase()).isEqualTo(Phase.INSURANCE);
		round.insure(false);

		assertThat(only(round)).isEqualTo(new HandResult(100, HandOutcome.BLACKJACK, 250));
	}

	@Test
	void insuranceOnlyDuringInsurancePhase() {
		Deck deck = new Deck("10 9 7 8");
		BlackjackRound round = BlackjackRound.deal(100, deck);

		assertThatThrownBy(() -> round.insure(true)).isInstanceOf(IllegalStateException.class);
	}

	// --- 딜러 진행(H17) ---

	@Test
	void dealerHitsSoftSeventeen() {
		Deck deck = new Deck("10 6 8 A 3");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.stand(deck);

		assertThat(round.visibleDealerCards()).hasSize(3);
		assertThat(HandValue.of(round.visibleDealerCards()).total()).isEqualTo(20);
		assertThat(only(round).outcome()).isEqualTo(HandOutcome.LOSE);
	}

	@Test
	void dealerStandsOnHardSeventeen() {
		Deck deck = new Deck("10 10 8 7");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.stand(deck);

		assertThat(round.visibleDealerCards()).hasSize(2);
		assertThat(only(round).outcome()).isEqualTo(HandOutcome.WIN);
	}

	// --- 히트·더블 ---

	@Test
	void bustEndsRoundWithoutDealerDrawing() {
		Deck deck = new Deck("10 9 6 5 K");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.hit(deck);

		assertThat(only(round)).isEqualTo(new HandResult(100, HandOutcome.LOSE, 0));
		assertThat(round.visibleDealerCards()).hasSize(2);
	}

	@Test
	void hittingTwentyOneStandsAutomatically() {
		Deck deck = new Deck("10 9 6 8 5");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.hit(deck);

		assertThat(only(round)).isEqualTo(new HandResult(100, HandOutcome.WIN, 200));
	}

	@Test
	void hitBelowTwentyOneKeepsTurn() {
		Deck deck = new Deck("2 9 3 8 4");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.hit(deck);

		assertThat(round.phase()).isEqualTo(Phase.PLAYER_TURN);
		assertThat(round.allowedActions()).containsExactlyInAnyOrder(BlackjackAction.HIT, BlackjackAction.STAND);
		assertThatThrownBy(() -> round.doubleDown(deck)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void doubleDrawsOneCardAndDoublesStake() {
		Deck deck = new Deck("5 9 6 8 10");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.doubleDown(deck);

		assertThat(only(round)).isEqualTo(new HandResult(200, HandOutcome.WIN, 400));
		assertThat(round.hands().get(0).doubled()).isTrue();
		assertThat(round.hands().get(0).cards()).hasSize(3);
	}

	@Test
	void doubleLosesTwiceTheStake() {
		Deck deck = new Deck("5 9 6 10 2");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.doubleDown(deck);

		assertThat(only(round)).isEqualTo(new HandResult(200, HandOutcome.LOSE, 0));
		assertThat(round.settlement().totalStake()).isEqualTo(200);
	}

	// --- 스플릿 ---

	@Test
	void splitPlaysEachHandAndAllowsDoubleAfterSplit() {
		// 첫 손 8+3에 더블해 10을 받아 21, 둘째 손 8+K=18, 딜러 9+7=16에서 6을 받아 버스트.
		Deck deck = new Deck("8 9 8 7 3 10 K 6");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		assertThat(round.allowedActions()).contains(BlackjackAction.SPLIT);
		round.split(deck);

		assertThat(round.hands()).hasSize(2);
		assertThat(round.activeHand()).isZero();
		assertThat(round.hands().get(1).cards()).hasSize(1);
		assertThat(round.allowedActions()).contains(BlackjackAction.DOUBLE).doesNotContain(BlackjackAction.SPLIT);
		round.doubleDown(deck);

		assertThat(round.activeHand()).isEqualTo(1);
		assertThat(round.hands().get(1).cards()).hasSize(2);
		round.stand(deck);

		assertThat(results(round)).containsExactly(new HandResult(200, HandOutcome.WIN, 400),
				new HandResult(100, HandOutcome.WIN, 200));
		assertThat(round.settlement().totalStake()).isEqualTo(300);
		assertThat(round.settlement().totalPayout()).isEqualTo(600);
	}

	@Test
	void tenValueCardsCanBeSplit() {
		Deck deck = new Deck("K 9 10 7");

		assertThat(BlackjackRound.deal(100, deck).allowedActions()).contains(BlackjackAction.SPLIT);
	}

	@Test
	void unpairedHandCannotSplit() {
		Deck deck = new Deck("9 9 8 7");
		BlackjackRound round = BlackjackRound.deal(100, deck);

		assertThat(round.allowedActions()).doesNotContain(BlackjackAction.SPLIT);
		assertThatThrownBy(() -> round.split(deck)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void splitOnlyOnce() {
		Deck deck = new Deck("8 9 8 7 8");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.split(deck);

		assertThat(round.hands().get(0).cards()).extracting(card -> card.rank().value()).containsExactly(8, 8);
		assertThat(round.allowedActions()).doesNotContain(BlackjackAction.SPLIT);
	}

	@Test
	void splitAcesGetOneCardEachAndTwentyOneIsNotBlackjack() {
		// A+K=21은 블랙잭이 아닌 일반 승리, A+5=소프트 16, 딜러 9+7=16에서 2를 받아 18.
		Deck deck = new Deck("A 9 A 7 K 5 2");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.split(deck);

		assertThat(results(round)).containsExactly(new HandResult(100, HandOutcome.WIN, 200),
				new HandResult(100, HandOutcome.LOSE, 0));
		assertThat(round.hands()).allMatch(PlayerHand::splitAces).allMatch(hand -> hand.cards().size() == 2);
		assertThat(deck.remaining()).isZero();
	}

	@Test
	void dealerDoesNotDrawWhenEverySplitHandBusts() {
		Deck deck = new Deck("8 9 8 7 5 K 6 K");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.split(deck);
		round.hit(deck);
		round.hit(deck);

		assertThat(results(round)).extracting(HandResult::outcome).containsExactly(HandOutcome.LOSE, HandOutcome.LOSE);
		assertThat(round.visibleDealerCards()).hasSize(2);
	}

	@Test
	void splitHandReachingTwentyOneMovesToNextHand() {
		// 첫 손 10+A=21(블랙잭 아님) 자동 종료, 둘째 손 10+9=19, 딜러 10+8=18.
		Deck deck = new Deck("10 10 K 8 A 9");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.split(deck);

		assertThat(round.activeHand()).isEqualTo(1);
		round.stand(deck);
		assertThat(results(round)).containsExactly(new HandResult(100, HandOutcome.WIN, 200),
				new HandResult(100, HandOutcome.WIN, 200));
	}

	// --- 요청 사이 저장·복원 ---

	@Test
	void restoredRoundContinuesExactlyLikeTheOriginal() {
		Deck deck = new Deck("8 9 8 7 3 10 K 6");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.split(deck);

		BlackjackRound restored = BlackjackRound.restore(round.state());
		assertThat(restored.state()).isEqualTo(round.state());
		assertThat(restored.allowedActions()).isEqualTo(round.allowedActions());
		assertThat(restored.visibleDealerCards()).hasSize(1);
		restored.doubleDown(deck);
		restored.stand(deck);

		assertThat(restored.settlement().totalPayout()).isEqualTo(600);
		assertThat(BlackjackRound.restore(restored.state()).settlement()).isEqualTo(restored.settlement());
	}

	// --- 잘못된 요청 ---

	@ParameterizedTest
	@ValueSource(longs = { 0, 50, 99, 150, 10_100, 20_000 })
	void rejectsInvalidStake(long stake) {
		assertThatThrownBy(() -> BlackjackRound.deal(stake, new Deck("10 9 7 8")))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void noActionsAfterSettlement() {
		Deck deck = new Deck("10 9 9 8 5");
		BlackjackRound round = BlackjackRound.deal(100, deck);
		round.stand(deck);

		assertThat(round.allowedActions()).isEmpty();
		assertThatThrownBy(() -> round.hit(deck)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> round.stand(deck)).isInstanceOf(IllegalStateException.class);
	}

	@RepeatedTest(20)
	void playsFullRoundFromRealShoe() {
		ShuffledShoe shoe = ShuffledShoe.newShoe(BlackjackRules.DECKS);
		BlackjackRound round = BlackjackRound.deal(100, shoe);
		while (round.phase() != Phase.SETTLED) {
			if (round.phase() == Phase.INSURANCE) {
				round.insure(false);
			}
			else if (round.allowedActions().contains(BlackjackAction.SPLIT)) {
				round.split(shoe);
			}
			else if (round.hands().get(round.activeHand()).value().total() < 17) {
				round.hit(shoe);
			}
			else {
				round.stand(shoe);
			}
		}

		assertThat(round.holeRevealed()).isTrue();
		assertThat(round.settlement().totalPayout()).isBetween(0L, round.settlement().totalStake() * 5 / 2);
	}
}
