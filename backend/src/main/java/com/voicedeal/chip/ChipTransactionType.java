package com.voicedeal.chip;

/**
 * chip_transactions.type. 게임 차감은 BET_DEBIT·POT_DEBIT, 관리자 수정은 증감 방향에 따라 부호를 가진다.
 * 세븐 포커는 앤티·베팅마다 POT_DEBIT, 받지 않은 베팅 반환은 POT_RETURN, 팟 지급은 SETTLEMENT다.
 * 관리자 메시지에 붙은 칩을 회원이 받으면 MESSAGE_GIFT, 상점 구매는 SHOP_PURCHASE(음수)다.
 */
public enum ChipTransactionType {
	INITIAL_GRANT, TOP_UP, BET_DEBIT, SETTLEMENT, REFUND, POT_DEBIT, POT_RETURN, ADMIN_ADJUSTMENT, MESSAGE_GIFT, SHOP_PURCHASE
}
