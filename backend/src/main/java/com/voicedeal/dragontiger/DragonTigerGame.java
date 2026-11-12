package com.voicedeal.dragontiger;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.voicedeal.card.Card;

/** 드래곤 타이거 한 판의 순수 규칙: 카드 두 장(드래곤·타이거)과 자리별 베팅으로 결과와 지급액을 계산한다. */
public final class DragonTigerGame {

	public static final int DECKS = 8;
	public static final long MIN_STAKE = 100;
	public static final long STAKE_UNIT = 100;
	/** 한 자리에 걸 수 있는 최대 금액. 관리자 잔액 수정 상한(1조)과 같아 실제로는 잔액이 먼저 막는다. */
	public static final long MAX_STAKE = 1_000_000_000_000L;

	public enum Winner {
		DRAGON, TIGER, TIE
	}

	/** HALF는 타이에서 드래곤·타이거 베팅의 절반을 돌려받은 경우다. DB bets.outcome에는 LOSE로 저장한다. */
	public enum Outcome {
		WIN, LOSE, HALF
	}

	public record Bet(DragonTigerSpot spot, long stake) {
	}

	/** payout은 원금 포함 지급액(지면 0)이다. */
	public record BetResult(DragonTigerSpot spot, long stake, Outcome outcome, long payout) {
	}

	public record Round(Card dragon, Card tiger, int dragonRank, int tigerRank, Winner winner, boolean suitedTie,
			List<BetResult> bets, long totalStake, long totalPayout) {
	}

	private DragonTigerGame() {
	}

	/** 카드 서열: A가 가장 낮은 1, K가 가장 높은 13. 무늬는 승패에 쓰지 않는다. */
	public static int rank(Card card) {
		return card.rank().ordinal() + 1;
	}

	/** 자리마다 100칩 이상 100칩 단위, 같은 자리는 한 번, 한 판 합계 100칩 이상(최대 없음, 잔액까지). 위반 시 IllegalArgumentException. */
	public static long validateBets(List<Bet> bets) {
		if (bets == null || bets.isEmpty()) {
			throw new IllegalArgumentException("at least one bet is required");
		}
		Set<DragonTigerSpot> spots = EnumSet.noneOf(DragonTigerSpot.class);
		long total = 0;
		for (Bet bet : bets) {
			if (bet == null || bet.spot() == null || !spots.add(bet.spot())) {
				throw new IllegalArgumentException("each spot must appear once");
			}
			if (bet.stake() < MIN_STAKE || bet.stake() % STAKE_UNIT != 0) {
				throw new IllegalArgumentException("stake must be at least " + MIN_STAKE + " in units of " + STAKE_UNIT);
			}
			// 잔액 상한(1조)보다 큰 금액은 어차피 걸 수 없다. 합계·지급 계산이 long을 넘지 않게 여기서 막는다(2026-11-11 점검 ⑬).
			if (bet.stake() > MAX_STAKE) {
				throw new IllegalArgumentException("stake too large: " + bet.stake());
			}
			total += bet.stake();
		}
		return total;
	}

	public static Round play(Card dragon, Card tiger, List<Bet> bets) {
		long totalStake = validateBets(bets);
		int dragonRank = rank(dragon);
		int tigerRank = rank(tiger);
		Winner winner = dragonRank > tigerRank ? Winner.DRAGON : dragonRank < tigerRank ? Winner.TIGER : Winner.TIE;
		boolean suitedTie = winner == Winner.TIE && dragon.suit() == tiger.suit();
		List<BetResult> results = new ArrayList<>();
		long totalPayout = 0;
		for (Bet bet : bets) {
			long payout = bet.spot().payout(bet.stake(), winner, suitedTie);
			Outcome outcome = payout == 0 ? Outcome.LOSE : payout < bet.stake() ? Outcome.HALF : Outcome.WIN;
			results.add(new BetResult(bet.spot(), bet.stake(), outcome, payout));
			totalPayout += payout;
		}
		return new Round(dragon, tiger, dragonRank, tigerRank, winner, suitedTie, List.copyOf(results), totalStake,
				totalPayout);
	}
}
