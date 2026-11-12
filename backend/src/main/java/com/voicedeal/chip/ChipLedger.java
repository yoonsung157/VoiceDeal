package com.voicedeal.chip;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 칩이 움직이는 곳은 모두 여기를 거친다: 잔액 쓰기(users.chip_balance)와 거래 한 줄(chip_transactions)이 항상 같이 남는다.
 * 호출하는 쪽이 회원 줄을 이미 잠그고(users.lockBalance) 그 잔액을 넘기며, 새 잔액을 돌려받는다. 잠금은 여기서 하지 않는다.
 * 잔액 쓰기와 거래 기록은 DB 명령 하나로 보낸다(ChipTransactionRepository.record).
 */
@Component
@Profile("!skeleton")
public class ChipLedger {

	/** 한 요청 안의 칩 이동 하나. amount는 거래에 남는 부호 그대로다(차감은 음수). */
	public record Move(Long betId, ChipTransactionType type, long amount) {

		/** 칩을 뺀다(BET_DEBIT 등). stake는 양수로 넘긴다. */
		public static Move debit(Long betId, ChipTransactionType type, long stake) {
			return new Move(betId, type, -stake);
		}

		/** 칩을 준다(SETTLEMENT·REFUND 등). */
		public static Move credit(Long betId, ChipTransactionType type, long payout) {
			return new Move(betId, type, payout);
		}
	}

	private final ChipTransactionRepository transactions;

	public ChipLedger(ChipTransactionRepository transactions) {
		this.transactions = transactions;
	}

	/** 칩을 빼고 거래를 남긴다. 거래 금액은 -amount, balance_after는 뺀 뒤 잔액이다. */
	public long debit(long userId, long balance, long amount, long actionRequestId, Long betId, ChipTransactionType type) {
		return apply(userId, balance, actionRequestId, List.of(Move.debit(betId, type, amount)));
	}

	/** 지급하고 거래를 남긴다. 지급 0은 잔액도 거래도 건드리지 않는다. */
	public long credit(long userId, long balance, long amount, long actionRequestId, Long betId, ChipTransactionType type) {
		return apply(userId, balance, actionRequestId, List.of(Move.credit(betId, type, amount)));
	}

	/**
	 * 베팅과 상관없는 이동 하나(상점 구매·우편 칩·관리자 조정)를 남기고 거래 id를 돌려준다. 그 id를 다른 표(산 상품, 받은 메시지,
	 * 관리자 기록)가 가리킨다. amount는 거래에 남는 부호 그대로이고 0이면 안 된다(DB 제약). 새 잔액은 balance + amount다.
	 */
	public long recordOne(long userId, long balance, long amount, long actionRequestId, ChipTransactionType type) {
		if (amount == 0) {
			throw new IllegalArgumentException("amount must not be 0");
		}
		return transactions.recordOne(userId, actionRequestId, type, amount, Math.addExact(balance, amount));
	}

	/**
	 * 여러 이동을 순서대로 거래 줄로 남기고(각 줄의 balance_after는 그 이동 뒤 잔액), 잔액은 마지막 값으로 한 번만 쓴다.
	 * 금액 0인 이동은 거래를 만들지 않는다. 남는 이동이 없으면 DB에 아무것도 쓰지 않는다.
	 */
	public long apply(long userId, long balance, long actionRequestId, List<Move> moves) {
		List<ChipTransactionRepository.Row> rows = new java.util.ArrayList<>(moves.size());
		for (Move move : moves) {
			if (move.amount() == 0) {
				continue;
			}
			balance += move.amount();
			rows.add(new ChipTransactionRepository.Row(move.betId(), move.type(), move.amount(), balance));
		}
		if (!rows.isEmpty()) {
			transactions.record(userId, actionRequestId, balance, rows);
		}
		return balance;
	}
}
