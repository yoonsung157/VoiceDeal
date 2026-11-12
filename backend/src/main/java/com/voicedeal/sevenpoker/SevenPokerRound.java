package com.voicedeal.sevenpoker;

import java.util.List;

import com.voicedeal.card.CardSource;

/**
 * 세븐 포커 한 판의 진행 상태. 진행과 베팅은 {@link StudRound}에 있고, 히든 베팅이 끝나면 바로
 * {@link PotSettlement}로 정산한다. 이 게임은 {@link StudRound.Phase#DECLARE}에 들어가지 않는다.
 */
public final class SevenPokerRound extends StudRound {

	/** 요청 사이에 저장하는 판 전체 상태. 정산 전이면 settlement는 null, 행동할 사람이 없으면 actor는 -1이다. */
	public record State(Phase phase, int street, int actor, long currentBet, int raises, List<Integer> pending,
			List<SeatState> seats, boolean showdown, PotSettlement settlement) {
	}

	private PotSettlement settlement;

	private SevenPokerRound() {
	}

	/** 모두 앤티를 내고 4장씩 받는다. 한 장씩 좌석 순서대로 돌린다. */
	public static SevenPokerRound deal(List<Long> stacks, CardSource source) {
		SevenPokerRound round = new SevenPokerRound();
		round.dealFirstCards(stacks, source);
		return round;
	}

	public static SevenPokerRound restore(State state) {
		SevenPokerRound round = new SevenPokerRound();
		round.restoreFrom(state.phase(), state.street(), state.actor(), state.currentBet(), state.raises(), state.pending(),
				state.seats(), state.showdown());
		round.settlement = state.settlement();
		return round;
	}

	public State state() {
		return new State(phase(), street(), actor(), currentBet(), raises(), savedPending(), savedSeats(), showdown(),
				settlement);
	}

	@Override
	protected void finishBetting() {
		settle(true);
	}

	@Override
	protected List<Long> settleHands(boolean showdown) {
		long[] contributed = new long[seats.size()];
		PokerHand[] hands = new PokerHand[seats.size()];
		for (int i = 0; i < seats.size(); i++) {
			Seat seat = seats.get(i);
			contributed[i] = seat.contributed();
			if (!seat.folded()) {
				hands[i] = PokerHand.evaluate(seat.all());
			}
		}
		settlement = PotSettlement.settle(contributed, hands);
		return settlement.payouts();
	}

	public PotSettlement settlement() {
		return settlement;
	}
}
