package com.voicedeal.hilo;

import java.util.ArrayList;
import java.util.List;

import com.voicedeal.card.CardSource;
import com.voicedeal.sevenpoker.PokerHand;
import com.voicedeal.sevenpoker.StudRound;

/**
 * 하이로우 한 판의 진행 상태. 진행과 베팅은 세븐 포커와 같아 {@link StudRound}를 쓰고(좌석은 0부터 차례 순서),
 * 히든 베팅이 끝나면 남은 사람이 모두 동시에 하이·로우·스윙을 선언한 뒤 {@link HiLoSettlement}로 정산한다.
 * 혼자 남으면 선언 없이 이긴다.
 */
public final class HiLoRound extends StudRound {

	/** 요청 사이에 저장하는 판 전체 상태. 정산 전이면 settlement는 null, 행동할 사람이 없으면 actor는 -1이다. */
	public record State(Phase phase, int street, int actor, long currentBet, int raises, List<Integer> pending,
			List<SeatState> seats, boolean showdown, List<Declaration> declarations, HiLoSettlement settlement) {
	}

	private final List<Declaration> declarations = new ArrayList<>();
	private HiLoSettlement settlement;

	private HiLoRound() {
	}

	/** 모두 앤티를 내고 4장씩 받는다. 한 장씩 좌석 순서대로 돌린다. */
	public static HiLoRound deal(List<Long> stacks, CardSource source) {
		HiLoRound round = new HiLoRound();
		round.dealFirstCards(stacks, source);
		return round;
	}

	public static HiLoRound restore(State state) {
		HiLoRound round = new HiLoRound();
		round.restoreFrom(state.phase(), state.street(), state.actor(), state.currentBet(), state.raises(), state.pending(),
				state.seats(), state.showdown());
		if (state.declarations() != null) {
			round.declarations.addAll(state.declarations());
		}
		round.settlement = state.settlement();
		return round;
	}

	public State state() {
		return new State(phase(), street(), actor(), currentBet(), raises(), savedPending(), savedSeats(), showdown(),
				new ArrayList<>(declarations), settlement);
	}

	/** 남은 사람이 선언을 고르기 시작한다. */
	@Override
	protected void finishBetting() {
		phase = Phase.DECLARE;
		actor = -1;
		pending.clear();
		declarations.clear();
		for (int i = 0; i < seats.size(); i++) {
			declarations.add(null);
		}
	}

	// --- 선언 ---

	/** 로우는 숫자가 다른 5장이 있어야 선언할 수 있다(스윙도 같다). 모두 고르면 정산한다. */
	public void declare(int seat, Declaration declaration) {
		require(Phase.DECLARE);
		if (seat(seat).folded() || declarations.get(seat) != null) {
			throw new IllegalStateException("cannot declare: " + seat);
		}
		if (declaration.low() && lowOf(seat) == null) {
			throw new IllegalArgumentException("no low hand: " + seat);
		}
		declarations.set(seat, declaration);
		boolean all = true;
		for (int i = 0; i < seats.size(); i++) {
			if (!seats.get(i).folded() && declarations.get(i) == null) {
				all = false;
			}
		}
		if (all) {
			settle(true);
		}
	}

	/** 선언 제한 시간이 지나면 아직 고르지 않은 사람은 하이로 본다. */
	public void timeoutDeclare() {
		require(Phase.DECLARE);
		for (int i = 0; i < seats.size(); i++) {
			if (!seats.get(i).folded() && declarations.get(i) == null) {
				declarations.set(i, Declaration.HIGH);
			}
		}
		settle(true);
	}

	public boolean hasDeclared(int seat) {
		return phase == Phase.DECLARE || phase == Phase.SETTLED ? declarations.size() > seat && declarations.get(seat) != null
				: false;
	}

	/** seat의 선언. 정산 뒤 또는 본인만 볼 수 있게 하는 것은 API 계층이 정한다. 선언이 없으면 null. */
	public Declaration declaration(int seat) {
		return declarations.size() > seat ? declarations.get(seat) : null;
	}

	@Override
	protected List<Long> settleHands(boolean showdown) {
		int n = seats.size();
		long[] contributed = new long[n];
		PokerHand[] highs = new PokerHand[n];
		LowHand[] lows = new LowHand[n];
		Declaration[] declared = new Declaration[n];
		for (int i = 0; i < n; i++) {
			Seat seat = seats.get(i);
			contributed[i] = seat.contributed();
			if (!seat.folded()) {
				highs[i] = PokerHand.evaluate(seat.all());
				lows[i] = lowOf(i);
				declared[i] = showdown ? declarations.get(i) : null;
			}
		}
		settlement = HiLoSettlement.settle(contributed, highs, lows, declared);
		return settlement.payouts();
	}

	/** seat의 로우 패(모든 카드 기준). 숫자가 다른 카드가 5장보다 적으면 null. */
	public LowHand lowOf(int seat) {
		return LowHand.best(seat(seat).all()).orElse(null);
	}

	public HiLoSettlement settlement() {
		return settlement;
	}
}
