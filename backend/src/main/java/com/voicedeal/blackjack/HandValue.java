package com.voicedeal.blackjack;

import java.util.List;

import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;

/** 블랙잭 점수. soft는 에이스 하나를 11로 세고도 21 이하인 경우다(예: A+6 = 소프트 17). */
public record HandValue(int total, boolean soft) {

	public static HandValue of(List<Card> cards) {
		int hard = 0;
		boolean hasAce = false;
		for (Card card : cards) {
			hard += card.rank().value();
			hasAce |= card.rank() == Rank.ACE;
		}
		// 에이스는 많아야 하나만 11로 셀 수 있다. 둘을 11로 세면 22로 버스트다.
		if (hasAce && hard + 10 <= 21) {
			return new HandValue(hard + 10, true);
		}
		return new HandValue(hard, false);
	}

	public boolean bust() {
		return total > 21;
	}

	/** 처음 두 장이 정확히 21. 스플릿 손인지는 {@link PlayerHand}가 판단한다. */
	public static boolean natural(List<Card> cards) {
		return cards.size() == 2 && of(cards).total() == 21;
	}
}
