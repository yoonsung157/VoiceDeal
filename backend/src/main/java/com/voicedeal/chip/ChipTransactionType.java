package com.voicedeal.chip;

/**
 * chip_transactions.type. 차감(BET_DEBIT·POT_DEBIT)만 음수 금액이다.
 * 세븐 포커는 앤티·베팅마다 POT_DEBIT, 받지 않은 베팅 반환은 POT_RETURN, 팟 지급은 SETTLEMENT다.
 */
public enum ChipTransactionType {
	INITIAL_GRANT, TOP_UP, BET_DEBIT, SETTLEMENT, REFUND, POT_DEBIT, POT_RETURN
}
