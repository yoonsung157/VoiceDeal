package com.voicedeal.livetable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.voicedeal.chip.ChipService;
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

/**
 * 공유 판 네 게임(바카라·드래곤 타이거·크래시·경주)이 함께 쓰는 의존성과 칩 기록 순서.
 * 칩 차감·지급은 지금처럼 잔액 고치기(users.updateBalance) 뒤 거래 기록(chip_transactions) 한 줄이다.
 * 이것을 ChipService로 옮기는 일은 점검 묶음 E 뒤로 미뤘다(2026-11-12).
 */
@Component
@Profile("!skeleton")
public class LiveTableSupport {

	final UserRepository users;
	final ChipTransactionRepository transactions;
	final IdempotentRequests requests;
	final GameSessionRepository sessions;
	final LiveTableRepository tables;
	final LiveTableNotifier notifier;
	final SharedViews views;

	public LiveTableSupport(UserRepository users, ChipTransactionRepository transactions, IdempotentRequests requests,
			GameSessionRepository sessions, LiveTableRepository tables, LiveTableNotifier notifier, SharedViews views) {
		this.users = users;
		this.transactions = transactions;
		this.requests = requests;
		this.sessions = sessions;
		this.tables = tables;
		this.notifier = notifier;
		this.views = views;
	}

	/** 사용자 잔액을 잠근다(잠금 순서: 사용자 → 테이블). */
	public long lockBalance(long userId) {
		return users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
	}

	/** 정산할 사람들을 id 오름차순으로 잠근다(서로 기다리는 일이 없게). */
	public Map<Long, Long> lockUsers(List<Long> sortedUserIds) {
		Map<Long, Long> balances = new HashMap<>();
		for (long id : sortedUserIds) {
			balances.put(id, lockBalance(id));
		}
		return balances;
	}

	/** 그 테이블의 내 자리. 처음 걸면 만든다. */
	public long seat(long sessionId, long userId) {
		return tables.seat(sessionId, userId).orElseGet(() -> tables.addSeat(sessionId, userId));
	}

	/** 그 판의 자리(bets.target)별 합계와 건 사람 수(취소한 것 빼고). */
	public List<LiveTableRepository.Total> totals(long roundId) {
		return tables.totals(roundId);
	}

	/** 건 칩을 잔액에서 뺀다. 바뀐 잔액을 돌려준다. */
	public long debit(long userId, long actionRequestId, long betId, long stake, long balance) {
		long after = balance - stake;
		users.updateBalance(userId, after);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -stake, after);
		return after;
	}

	/** 돌려주거나(REFUND) 지급한다(SETTLEMENT). 바뀐 잔액을 돌려준다. */
	public long credit(long userId, long actionRequestId, long betId, ChipTransactionType type, long amount, long balance) {
		long after = balance + amount;
		users.updateBalance(userId, after);
		transactions.insert(userId, actionRequestId, betId, type, amount, after);
		return after;
	}

	/** 조회한 잔액. 없는 사용자면 USER_NOT_FOUND. */
	public static long balance(PhasedTable.ViewState<?> state) {
		if (state.balance() == null) {
			throw ChipService.userNotFound();
		}
		return state.balance();
	}
}
