package com.voicedeal.livetable;

import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;

import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;

/**
 * 크래시·경주처럼 테이블 하나에서 서버가 판을 진행하는 게임의 공통 뼈대:
 * 베팅(BETTING) → 진행(RUNNING) → 결과 보여 주기(SHOWING) → 다음 판(보는 사람이 없으면 쉼, IDLE).
 * 한 사람 한 판에 한 번 걸고, 마감 전에는 취소할 수 있다. 하위 클래스는 무엇을 걸고 누가 이기는지만 정한다.
 *
 * 잠금 순서: 베팅·취소·멈추기는 사용자 → 테이블(공유 잠금). 판 끝내기는 건 사람들을 id 순서로 먼저 잠근 뒤
 * 테이블을 배타 잠금한다. 같은 베팅은 ACCEPTED일 때만 정산하므로 두 번 지급하지 않는다.
 * 트랜잭션은 하위 클래스의 공개 메서드(@Transactional)가 연다.
 */
public abstract class RoundTableService<T extends PhasedTable, B extends RoundTableRepository.Bet> {

	protected final String game;
	protected final RoundTableRepository<T, B> repo;
	protected final LiveTableSupport support;
	protected final IdempotentRequests requests;
	protected final GameSessionRepository sessions;
	protected final LiveTableNotifier notifier;
	protected final SharedViews views;
	protected final SecureRandom random = new SecureRandom();
	private final String actionBet;
	private final String actionCancel;
	private final String actionSettle;
	private final int bettingSeconds;
	private final int showSeconds;

	protected RoundTableService(String game, String actionPrefix, int bettingSeconds, int showSeconds,
			RoundTableRepository<T, B> repo, LiveTableSupport support) {
		this.game = game;
		this.repo = repo;
		this.support = support;
		this.requests = support.requests;
		this.sessions = support.sessions;
		this.notifier = support.notifier;
		this.views = support.views;
		this.actionBet = actionPrefix + "_BET";
		this.actionCancel = actionPrefix + "_CANCEL";
		this.actionSettle = actionPrefix + "_SETTLE";
		this.bettingSeconds = bettingSeconds;
		this.showSeconds = showSeconds;
	}

	/** 조회: 테이블 상태·DB 시각·잔액 한 번(사람마다 다른 잔액이 들어 있다). */
	protected PhasedTable.ViewState<T> viewState(long userId) {
		return repo.viewState(userId);
	}

	/** 조회의 공통 부분. 판·단계가 같고 그 뒤로 커밋된 변화가 없으면 다시 읽지 않는다. */
	protected <V> V shared(T table, Function<T, V> loader) {
		return views.get(game, table.viewKey(), () -> loader.apply(table));
	}

	/** 내 베팅(한 판에 하나). */
	protected B myBet(long roundId, long userId) {
		return repo.bets(roundId, userId).stream().findFirst().orElse(null);
	}

	/**
	 * 이번 판에 건다. 한 판에 한 번, 건 칩은 바로 잔액에서 빠진다. 요청 모양 검사와 hash는 하위 클래스가 먼저 한다.
	 *
	 * @param afterInsert 베팅 줄을 만든 직후(칩을 빼기 전) 게임별 줄을 더한다(크래시의 crash_bets).
	 * @param response 바뀐 잔액으로 응답을 만든다.
	 */
	protected <R> R placeBet(long userId, UUID requestId, long roundId, String hash, Class<R> type, String target,
			long stake, LongConsumer afterInsert, LongFunction<R> response) {
		long balance = support.lockBalance(userId);
		var replayed = requests.replay(userId, requestId, actionBet, hash, type);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		sessions.requireNotSeatedInSevenPoker(userId);
		T table = repo.lockShared();
		requireRound(table, roundId);
		if (!table.open()) {
			throw ApiException.conflict("BETTING_CLOSED", "베팅 시간이 끝났어요. 다음 판에 걸어 주세요.");
		}
		long seat = support.seat(table.sessionId(), userId);
		if (!repo.bets(roundId, userId).isEmpty()) {
			throw ApiException.conflict("ALREADY_BET", "이번 판에 이미 걸었어요. 바꾸려면 취소하고 다시 걸어 주세요.");
		}
		if (balance < stake) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}
		long actionRequestId = requests.begin(userId, requestId, actionBet, hash);
		long betId = support.tables.insertBet(roundId, seat, target, stake);
		afterInsert.accept(betId);
		balance = support.debit(userId, actionRequestId, betId, stake, balance);
		R result = response.apply(balance);
		requests.complete(actionRequestId, result);
		notifier.tableChanged(game);
		return result;
	}

	/** 베팅 마감 전에 이번 판 베팅을 물린다. response는 물린 베팅과 바뀐 잔액으로 응답을 만든다. */
	protected <R> R cancelBet(long userId, UUID requestId, Long roundId, Class<R> type, BiFunction<B, Long, R> response) {
		requireRequest(requestId, roundId);
		String hash = RequestHash.of(actionCancel, "roundId=" + roundId);
		long balance = support.lockBalance(userId);
		var replayed = requests.replay(userId, requestId, actionCancel, hash, type);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		T table = repo.lockShared();
		requireRound(table, roundId);
		if (!table.open()) {
			throw ApiException.conflict("BETTING_CLOSED", "베팅 시간이 끝나 취소할 수 없어요.");
		}
		B bet = requireBet(roundId, userId);
		long actionRequestId = requests.begin(userId, requestId, actionCancel, hash);
		support.tables.refundBet(bet.id());
		balance = support.credit(userId, actionRequestId, bet.id(), ChipTransactionType.REFUND, bet.stake(), balance);
		R result = response.apply(bet, balance);
		requests.complete(actionRequestId, result);
		notifier.tableChanged(game);
		return result;
	}

	protected static void requireRequest(UUID requestId, Long roundId) {
		if (requestId == null || roundId == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, roundId가 필요합니다.");
		}
	}

	protected static void requireRound(PhasedTable table, long roundId) {
		if (table.roundId() == null || table.roundId() != roundId) {
			throw ApiException.conflict("STALE_ROUND", "판이 바뀌었어요. 지금 판을 다시 확인해 주세요.");
		}
	}

	protected B requireBet(long roundId, long userId) {
		B bet = myBet(roundId, userId);
		if (bet == null) {
			throw ApiException.conflict("NO_BET", "이번 판에 건 칩이 없어요.");
		}
		return bet;
	}

	/**
	 * 베팅 마감 시각이 지났으면 진행을 시작한다(진행 중인 베팅 요청이 끝날 때까지 기다림). 시작했으면 true.
	 *
	 * @param runningSeconds 진행 단계의 길이(초). null이면 끝 시각 없이 둔다(크래시는 터지는 시각으로 끝남).
	 */
	protected boolean startRound(Function<T, Double> runningSeconds) {
		T table = repo.lock();
		if (!"BETTING".equals(table.phase()) || !table.due()) {
			return false;
		}
		repo.markStarted(table.roundId());
		repo.setPhase("RUNNING", table.roundId(), runningSeconds.apply(table));
		notifier.phaseChanged(game);
		return true;
	}

	/**
	 * 진행이 끝난 판을 정산하고 결과를 보여 주는 단계로 넘긴다. payWinners가 받을 사람을 {@link #pay}로 지급한 뒤
	 * 남은 베팅은 한 번에 진 것으로 남긴다.
	 */
	protected void endRound(BiConsumer<T, Map<Long, Long>> payWinners) {
		T peek = repo.find();
		if (!"RUNNING".equals(peek.phase()) || !peek.due()) {
			return;
		}
		Map<Long, Long> balances = support.lockUsers(support.tables.bettorIds(peek.roundId()));
		T table = repo.lock();
		if (!"RUNNING".equals(table.phase()) || !table.due() || !peek.roundId().equals(table.roundId())) {
			return;
		}
		long roundId = table.roundId();
		payWinners.accept(table, balances);
		repo.loseRest(roundId);
		repo.markEnded(roundId);
		sessions.settleRound(roundId);
		repo.setPhase("SHOWING", roundId, (double) showSeconds);
		notifier.phaseChanged(game);
	}

	/**
	 * 정산한(settled가 true인) 베팅에 지급한다. 베팅마다 요청 기록(action_requests) 하나와 거래 기록 한 줄을 남긴다.
	 *
	 * @param record 요청 기록에 남길 결과
	 */
	protected void pay(B bet, long roundId, long payout, Map<Long, Long> balances, Object record) {
		long userId = bet.userId();
		long actionRequestId = requests.begin(userId, UUID.randomUUID(), actionSettle,
				RequestHash.of(actionSettle, "roundId=" + roundId, "betId=" + bet.id()));
		long balance = support.credit(userId, actionRequestId, bet.id(), ChipTransactionType.SETTLEMENT, payout,
				balances.get(userId));
		balances.put(userId, balance);
		requests.complete(actionRequestId, record);
	}

	/**
	 * 쉬는 테이블이나 결과 보여 주기가 끝난 테이블에서 다음 판을 연다. 보는 사람이 없으면 쉰다(IDLE).
	 *
	 * @param insertRound 새 판 id로 게임별 판 줄(터질 배수, 경주 결과)을 만든다.
	 */
	protected void advanceRound(int watchers, String rulesSnapshot, LongConsumer insertRound) {
		T table = repo.lock();
		switch (table.next(watchers)) {
			case WAIT -> {
			}
			case REST -> {
				repo.setPhase("IDLE", table.roundId(), null);
				notifier.phaseChanged(game);
			}
			case OPEN -> {
				int roundNo = sessions.lastRoundNo(table.sessionId()) + 1;
				long roundId = sessions.createRound(table.sessionId(), roundNo, rulesSnapshot);
				insertRound.accept(roundId);
				repo.setPhase("BETTING", roundId, (double) bettingSeconds);
				notifier.phaseChanged(game);
			}
		}
	}
}
