package com.voicedeal.ultimateholdem;

import java.util.ArrayList;
import java.util.List;

import com.voicedeal.card.Card;
import com.voicedeal.poker.StandardHand;
import com.voicedeal.poker.StandardHand.Category;

/**
 * 얼티밋 텍사스 홀덤의 순수 규칙(PROJECT.md "얼티밋 홀덤 규칙").
 * 앤티 = 블라인드(필수), 트립스는 선택. 프리플롭 4배·3배, 플롭 2배, 리버 1배 플레이 또는 체크(리버는 폴드).
 * 딜러는 원페어 이상이면 자격이 있고, 자격이 없으면 앤티는 돌려준다.
 */
public final class UltimateHoldemRules {

	public static final long MIN_ANTE = 100;
	public static final long STAKE_UNIT = 100;

	public enum Phase {
		PREFLOP, FLOP, RIVER, SETTLED
	}

	/** 플레이어 행동. 배수는 앤티 기준 플레이 금액이다. */
	public enum Action {
		PLAY_4X(4), PLAY_3X(3), PLAY_2X(2), PLAY_1X(1), CHECK(0), FOLD(0);

		private final int multiple;

		Action(int multiple) {
			this.multiple = multiple;
		}

		public int multiple() {
			return multiple;
		}
	}

	public enum Spot {
		ANTE, BLIND, PLAY, TRIPS;

		/** bets.target 값(20자 제한). */
		public String target() {
			return "UTH_" + name();
		}
	}

	/** PUSH는 원금만 돌려받은 경우다. */
	public enum Outcome {
		WIN, PUSH, LOSE
	}

	/** payout은 원금 포함 지급액(지면 0). */
	public record BetResult(Spot spot, long stake, Outcome outcome, long payout) {
	}

	public record Showdown(StandardHand player, StandardHand dealer, boolean dealerQualifies, int winner,
			List<BetResult> bets, long totalStake, long totalPayout) {
		/** winner: 1 플레이어 승, 0 무승부, -1 딜러 승(폴드 포함). */
	}

	private UltimateHoldemRules() {
	}

	public static void validateStakes(long ante, long trips) {
		// 최대 금액은 없다(2026-11-03 사용자 결정 "싹다 배팅제한 없애고", 잔액까지). 잔액 검사는 베팅을 받는 서비스가 한다.
		if (ante < MIN_ANTE || ante % STAKE_UNIT != 0) {
			throw new IllegalArgumentException("ante: " + ante);
		}
		if (trips != 0 && (trips < STAKE_UNIT || trips % STAKE_UNIT != 0)) {
			throw new IllegalArgumentException("trips: " + trips);
		}
		// 잔액 상한(1조)보다 큰 금액은 어차피 걸 수 없다. "앤티×3+트립스" 같은 계산이 long을 넘지 않게 막는다(2026-11-11 점검 ⑬).
		if (ante > MAX_STAKE || trips > MAX_STAKE) {
			throw new IllegalArgumentException("stake too large");
		}
	}

	/** 한 자리에 걸 수 있는 최대 금액. 관리자 잔액 수정 상한(1조)과 같아 실제로는 잔액이 먼저 막는다. */
	public static final long MAX_STAKE = 1_000_000_000_000L;

	/** 지금 단계에서 할 수 있는 행동. */
	public static List<Action> allowed(Phase phase) {
		return switch (phase) {
			case PREFLOP -> List.of(Action.PLAY_4X, Action.PLAY_3X, Action.CHECK);
			case FLOP -> List.of(Action.PLAY_2X, Action.CHECK);
			case RIVER -> List.of(Action.PLAY_1X, Action.FOLD);
			case SETTLED -> List.of();
		};
	}

	/** 블라인드: 플레이어가 이길 때만 족보 배당(원금 포함 배수 ×2, 3:2는 5/2). 스트레이트 미만 승리는 원금 반환. */
	static long blindPayout(long blind, Category category) {
		return switch (category) {
			case ROYAL_FLUSH -> blind * 501;
			case STRAIGHT_FLUSH -> blind * 51;
			case FOUR_OF_A_KIND -> blind * 11;
			case FULL_HOUSE -> blind * 4;
			case FLUSH -> blind * 5 / 2;
			case STRAIGHT -> blind * 2;
			default -> blind;
		};
	}

	/** 트립스: 딜러와 상관없이 플레이어 최종 족보로 배당(원금 포함). 폴드해도 받는다. */
	static long tripsPayout(long trips, Category category) {
		return switch (category) {
			case ROYAL_FLUSH -> trips * 51;
			case STRAIGHT_FLUSH -> trips * 41;
			case FOUR_OF_A_KIND -> trips * 31;
			case FULL_HOUSE -> trips * 9;
			case FLUSH -> trips * 8;
			case STRAIGHT -> trips * 5;
			case THREE_OF_A_KIND -> trips * 4;
			default -> 0;
		};
	}

	/**
	 * 정산. play가 0이고 folded면 폴드(앤티·블라인드를 잃음), 그 밖에는 패를 비교한다.
	 * 플레이어 승: 플레이 1:1, 앤티 1:1(딜러 자격 없으면 원금), 블라인드 표. 무승부: 앤티·블라인드·플레이 원금. 딜러 승: 모두 잃음.
	 */
	public static Showdown settle(List<Card> playerHole, List<Card> dealerHole, List<Card> board, long ante, long play,
			long trips, boolean folded) {
		List<Card> playerCards = new ArrayList<>(playerHole);
		playerCards.addAll(board);
		List<Card> dealerCards = new ArrayList<>(dealerHole);
		dealerCards.addAll(board);
		StandardHand player = StandardHand.best(playerCards);
		StandardHand dealer = StandardHand.best(dealerCards);
		boolean qualifies = dealer.category().compareTo(Category.ONE_PAIR) >= 0;
		int winner = folded ? -1 : Integer.signum(player.compareTo(dealer));

		List<BetResult> bets = new ArrayList<>();
		bets.add(switch (winner) {
			case 1 -> qualifies ? result(Spot.ANTE, ante, ante * 2) : result(Spot.ANTE, ante, ante);
			case 0 -> result(Spot.ANTE, ante, ante);
			default -> folded || qualifies ? result(Spot.ANTE, ante, 0) : result(Spot.ANTE, ante, ante);
		});
		bets.add(result(Spot.BLIND, ante, winner == 1 ? blindPayout(ante, player.category()) : winner == 0 ? ante : 0));
		if (play > 0) {
			bets.add(result(Spot.PLAY, play, winner == 1 ? play * 2 : winner == 0 ? play : 0));
		}
		if (trips > 0) {
			bets.add(result(Spot.TRIPS, trips, tripsPayout(trips, player.category())));
		}
		long totalStake = bets.stream().mapToLong(BetResult::stake).sum();
		long totalPayout = bets.stream().mapToLong(BetResult::payout).sum();
		return new Showdown(player, dealer, qualifies, winner, List.copyOf(bets), totalStake, totalPayout);
	}

	private static BetResult result(Spot spot, long stake, long payout) {
		Outcome outcome = payout > stake ? Outcome.WIN : payout == stake ? Outcome.PUSH : Outcome.LOSE;
		return new BetResult(spot, stake, outcome, payout);
	}
}
