package com.voicedeal.sevenpoker;

import static com.voicedeal.sevenpoker.SevenPokerAction.BBING;
import static com.voicedeal.sevenpoker.SevenPokerAction.CALL;
import static com.voicedeal.sevenpoker.SevenPokerAction.CHECK;
import static com.voicedeal.sevenpoker.SevenPokerAction.DDADANG;
import static com.voicedeal.sevenpoker.SevenPokerAction.DIE;
import static com.voicedeal.sevenpoker.SevenPokerAction.FULL;
import static com.voicedeal.sevenpoker.SevenPokerAction.HALF;
import static com.voicedeal.sevenpoker.SevenPokerAction.QUARTER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.voicedeal.card.ShuffledShoe;
import com.voicedeal.sevenpoker.SevenPokerRound.Phase;

/**
 * 카드는 좌석 순서로 한 장씩 4바퀴(0번 1장, 1번 1장, …) 돌린 순서, 그 뒤 4·5·6·7구를 남은 사람 좌석 순서로 적는다.
 * 기본 판은 0번 [2c 3c 4c Kd], 1번 [5h 6h 7h As]을 받아 둘 다 첫 장을 버리고 마지막 장을 공개한다.
 */
class SevenPokerRoundTest {

	private static final String FIRST = "2c 5h 3c 6h 4c 7h Kd As";
	private static final String REST = "9d 8s 9h 8d 2d 3d Qc Js";

	private static SevenPokerRound afterChoice(Cards deck, long... stacks) {
		List<Long> list = new ArrayList<>();
		for (long stack : stacks) {
			list.add(stack);
		}
		SevenPokerRound round = SevenPokerRound.deal(list, deck);
		round.choose(0, 0, 3, deck);
		round.choose(1, 0, 3, deck);
		return round;
	}

	private static SevenPokerRound standard(Cards deck) {
		return afterChoice(deck, 1_000, 1_000);
	}

	// --- 앤티와 초이스 ---

	@Test
	void dealTakesAnteAndGivesFourHiddenCards() {
		Cards deck = new Cards(FIRST);
		SevenPokerRound round = SevenPokerRound.deal(List.of(1_000L, 2_000L), deck);

		assertThat(round.phase()).isEqualTo(Phase.CHOICE);
		assertThat(round.pot()).isEqualTo(200);
		assertThat(round.stack(0)).isEqualTo(900);
		assertThat(round.stack(1)).isEqualTo(1_900);
		assertThat(round.downCount(0)).isEqualTo(4);
		assertThat(round.upCards(0)).isEmpty();
		assertThat(round.downCardsFor(0, 0)).isEqualTo(Cards.list("2c 3c 4c Kd"));
		assertThat(round.downCardsFor(1, 0)).isEmpty();
		assertThat(round.actor()).isEqualTo(-1);
	}

	@Test
	void choiceWaitsForEveryoneThenDealsFourthStreetUp() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = SevenPokerRound.deal(List.of(1_000L, 1_000L), deck);
		round.choose(0, 0, 3, deck);

		assertThat(round.phase()).isEqualTo(Phase.CHOICE);
		assertThat(round.hasChosen(0)).isTrue();
		assertThat(round.hasChosen(1)).isFalse();
		assertThatThrownBy(() -> round.choose(0, 1, 2, deck)).isInstanceOf(IllegalStateException.class);

		round.choose(1, 0, 3, deck);
		assertThat(round.phase()).isEqualTo(Phase.BETTING);
		assertThat(round.street()).isEqualTo(4);
		assertThat(round.upCards(0)).isEqualTo(Cards.list("Kd 9d"));
		assertThat(round.upCards(1)).isEqualTo(Cards.list("As 8s"));
		assertThat(round.downCardsFor(0, 0)).isEqualTo(Cards.list("3c 4c"));
	}

	@Test
	void choiceTimeoutDiscardsLowestAndOpensNextLowest() {
		Cards deck = new Cards("Kd 6h 2c 5h As 8h 3c 7h 9d 9s");
		SevenPokerRound round = SevenPokerRound.deal(List.of(1_000L, 1_000L), deck);
		round.choose(0, 0, 2, deck);
		round.timeoutChoice(deck);

		assertThat(round.upCards(0)).isEqualTo(Cards.list("As 9d"));
		assertThat(round.downCardsFor(0, 0)).isEqualTo(Cards.list("2c 3c"));
		assertThat(round.upCards(1)).isEqualTo(Cards.list("6h 9s"));
		assertThat(round.downCardsFor(1, 1)).isEqualTo(Cards.list("8h 7h"));
	}

	@Test
	void invalidChoiceIsRejected() {
		Cards deck = new Cards(FIRST);
		SevenPokerRound round = SevenPokerRound.deal(List.of(1_000L, 1_000L), deck);

		assertThatThrownBy(() -> round.choose(0, 1, 1, deck)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> round.choose(0, 0, 4, deck)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> round.choose(2, 0, 1, deck)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> round.act(0, CHECK, deck)).isInstanceOf(IllegalStateException.class);
	}

	// --- 베팅 ---

	@Test
	void highestOpenCardsActFirst() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = standard(deck);

		// 1번 A가 0번 K보다 높다
		assertThat(round.actor()).isEqualTo(1);
		assertThat(round.allowedActions(0)).isEmpty();
		assertThatThrownBy(() -> round.act(0, CHECK, deck)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void openingActionsAndAmounts() {
		SevenPokerRound round = standard(new Cards(FIRST + " " + REST));

		assertThat(round.allowedActions(1)).containsExactlyInAnyOrder(CHECK, BBING, QUARTER, HALF, FULL, DIE);
		assertThat(round.amountFor(1, BBING)).isEqualTo(100);
		// 판돈 200의 1/4은 50이라 최소 100칩
		assertThat(round.amountFor(1, QUARTER)).isEqualTo(100);
		assertThat(round.amountFor(1, HALF)).isEqualTo(100);
		assertThat(round.amountFor(1, FULL)).isEqualTo(200);
	}

	@Test
	void facingBetActionsCallFirstThenAddShareOfPot() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = standard(deck);
		round.act(1, HALF, deck);

		assertThat(round.pot()).isEqualTo(300);
		assertThat(round.actor()).isZero();
		assertThat(round.allowedActions(0)).containsExactlyInAnyOrder(CALL, DDADANG, QUARTER, HALF, FULL, DIE);
		assertThat(round.amountFor(0, CALL)).isEqualTo(100);
		assertThat(round.amountFor(0, DDADANG)).isEqualTo(200);
		// 콜 100을 맞춘 판돈 400 기준
		assertThat(round.amountFor(0, QUARTER)).isEqualTo(200);
		assertThat(round.amountFor(0, HALF)).isEqualTo(300);
		assertThat(round.amountFor(0, FULL)).isEqualTo(500);
	}

	@Test
	void onlyTwoRaisesPerStreet() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = standard(deck);
		round.act(1, HALF, deck);
		round.act(0, DDADANG, deck);
		assertThat(round.raises()).isEqualTo(1);
		round.act(1, HALF, deck);

		assertThat(round.raises()).isEqualTo(2);
		assertThat(round.streetBet(1)).isEqualTo(500);
		assertThat(round.allowedActions(0)).containsExactlyInAnyOrder(CALL, DIE);
		assertThat(round.amountFor(0, CALL)).isEqualTo(300);

		round.act(0, CALL, deck);
		assertThat(round.street()).isEqualTo(5);
		assertThat(round.raises()).isZero();
		assertThat(round.pot()).isEqualTo(1_200);
		assertThat(round.streetBet(0)).isZero();
	}

	@Test
	void everyoneElseDyingEndsHandWithoutShowdown() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = standard(deck);
		round.act(1, BBING, deck);
		round.act(0, DIE, deck);

		assertThat(round.phase()).isEqualTo(Phase.SETTLED);
		assertThat(round.showdown()).isFalse();
		assertThat(round.settlement().returned()).containsExactly(0L, 100L);
		assertThat(round.settlement().fee()).isEqualTo(10);
		assertThat(round.stack(1)).isEqualTo(1_090);
		assertThat(round.stack(0)).isEqualTo(900);
		assertThat(round.downCardsFor(0, 1)).isEmpty();
	}

	@Test
	void checkedDownHandGoesToShowdownWithHiddenSeventhCard() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = standard(deck);
		while (round.phase() == Phase.BETTING) {
			if (round.street() == 7) {
				assertThat(round.downCount(0)).isEqualTo(3);
				assertThat(round.upCards(0)).hasSize(4);
				assertThat(round.downCardsFor(1, 0)).isEmpty();
			}
			round.act(round.actor(), CHECK, deck);
		}

		assertThat(deck.remaining()).isZero();
		assertThat(round.showdown()).isTrue();
		// 0번 9 원페어가 1번 8 원페어를 이긴다
		assertThat(round.settlement().pots().get(0).winner()).isZero();
		assertThat(round.stack(0)).isEqualTo(1_090);
		assertThat(round.stack(1)).isEqualTo(900);
		assertThat(round.downCardsFor(1, 0)).isEqualTo(Cards.list("3c 4c Qc"));
	}

	@Test
	void bettingTimeoutChecksWhenPossibleOtherwiseDies() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = standard(deck);
		round.timeout(deck);
		assertThat(round.actor()).isZero();
		assertThat(round.phase()).isEqualTo(Phase.BETTING);

		round.act(0, BBING, deck);
		round.timeout(deck);
		assertThat(round.phase()).isEqualTo(Phase.SETTLED);
		assertThat(round.folded(1)).isTrue();
	}

	@Test
	void shortStackGoesAllInAndRemainingCardsAreDealt() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = afterChoice(deck, 1_000, 300);
		round.act(1, FULL, deck);
		assertThat(round.stack(1)).isZero();
		assertThat(round.contributed(1)).isEqualTo(300);

		round.act(0, CALL, deck);
		assertThat(round.phase()).isEqualTo(Phase.SETTLED);
		assertThat(round.street()).isEqualTo(7);
		assertThat(round.upCards(1)).hasSize(4);
		assertThat(round.downCount(1)).isEqualTo(3);
		assertThat(round.stack(0) + round.stack(1) + round.settlement().fee()).isEqualTo(1_300);
	}

	@Test
	void allInForLessThanCallStillCountsAsCall() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = afterChoice(deck, 2_000, 250);
		round.act(1, BBING, deck);
		round.act(0, FULL, deck);
		assertThat(round.allowedActions(1)).containsExactlyInAnyOrder(CALL, DIE);
		assertThat(round.amountFor(1, CALL)).isEqualTo(50);

		round.act(1, CALL, deck);
		assertThat(round.phase()).isEqualTo(Phase.SETTLED);
		// 0번이 더 건 금액 중 받지 않은 부분은 돌려받는다
		assertThat(round.settlement().returned().get(0)).isEqualTo(round.contributed(0) - 250);
	}

	// --- 저장·검증 ---

	@Test
	void stateRestoresMidHand() {
		Cards deck = new Cards(FIRST + " " + REST);
		SevenPokerRound round = standard(deck);
		round.act(1, HALF, deck);
		SevenPokerRound restored = SevenPokerRound.restore(round.state());

		assertThat(restored.state()).isEqualTo(round.state());
		assertThat(restored.allowedActions(0)).isEqualTo(round.allowedActions(0));
		assertThat(restored.amountFor(0, FULL)).isEqualTo(500);
	}

	@Test
	void rejectsSeatCountAndStackBelowAnte() {
		Cards deck = new Cards(FIRST);
		assertThatThrownBy(() -> SevenPokerRound.deal(List.of(1_000L), deck))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SevenPokerRound.deal(List.of(1L, 1L, 1L, 1L, 1L), deck))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SevenPokerRound.deal(List.of(1_000L, 99L), deck))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void fourPlayersEachGetFourCards() {
		SevenPokerRound round = SevenPokerRound.deal(List.of(1_000L, 1_000L, 1_000L, 1_000L),
				ShuffledShoe.newShoe(SevenPokerRules.DECKS));

		assertThat(round.seatCount()).isEqualTo(4);
		assertThat(round.pot()).isEqualTo(400);
		for (int seat = 0; seat < 4; seat++) {
			assertThat(round.downCount(seat)).isEqualTo(4);
		}
	}

	/** 무작위 판 수천 개를 끝까지 진행해 칩 총량이 보존되는지(남은 칩 + 수수료 = 시작 칩) 확인한다. */
	@Test
	void randomHandsAlwaysFinishAndConserveChips() {
		Random random = new Random(11);
		for (int hand = 0; hand < 3_000; hand++) {
			int players = 2 + random.nextInt(3);
			List<Long> stacks = new ArrayList<>();
			for (int i = 0; i < players; i++) {
				stacks.add(100L + 50L * random.nextInt(100));
			}
			ShuffledShoe shoe = ShuffledShoe.newShoe(SevenPokerRules.DECKS);
			SevenPokerRound round = SevenPokerRound.deal(stacks, shoe);
			for (int i = 0; i < players && round.phase() == Phase.CHOICE; i++) {
				if (random.nextBoolean()) {
					int discard = random.nextInt(4);
					round.choose(i, discard, (discard + 1 + random.nextInt(3)) % 4, shoe);
				}
			}
			if (round.phase() == Phase.CHOICE) {
				round.timeoutChoice(shoe);
			}
			int steps = 0;
			while (round.phase() == Phase.BETTING) {
				List<SevenPokerAction> allowed = new ArrayList<>(round.allowedActions(round.actor()));
				assertThat(allowed).isNotEmpty();
				if (random.nextInt(10) == 0) {
					round.timeout(shoe);
				}
				else {
					round.act(round.actor(), allowed.get(random.nextInt(allowed.size())), shoe);
				}
				assertThat(++steps).isLessThan(200);
			}

			assertThat(round.phase()).isEqualTo(Phase.SETTLED);
			long after = round.settlement().fee();
			for (int seat = 0; seat < players; seat++) {
				assertThat(round.stack(seat)).isNotNegative();
				after += round.stack(seat);
				if (round.showdown() && !round.folded(seat)) {
					assertThat(round.upCards(seat)).hasSize(4);
					assertThat(round.downCount(seat)).isEqualTo(3);
				}
			}
			assertThat(after).isEqualTo(stacks.stream().mapToLong(Long::longValue).sum());
		}
	}
}
