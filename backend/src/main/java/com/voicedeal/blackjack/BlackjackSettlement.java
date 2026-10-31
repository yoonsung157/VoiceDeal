package com.voicedeal.blackjack;

import java.util.List;

/**
 * 판 전체 정산. payout은 모두 원금 포함 총 지급액이다.
 * insuranceStake가 0이면 보험을 들지 않은 것이다.
 */
public record BlackjackSettlement(List<HandResult> hands, long insuranceStake, long insurancePayout) {

	public record HandResult(long stake, HandOutcome outcome, long payout) {
	}

	public BlackjackSettlement {
		hands = List.copyOf(hands);
	}

	/** 더블·스플릿·보험을 포함해 이 판에 건 총액. */
	public long totalStake() {
		return hands.stream().mapToLong(HandResult::stake).sum() + insuranceStake;
	}

	public long totalPayout() {
		return hands.stream().mapToLong(HandResult::payout).sum() + insurancePayout;
	}
}
