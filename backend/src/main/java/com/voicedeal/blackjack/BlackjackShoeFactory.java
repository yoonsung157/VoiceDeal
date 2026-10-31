package com.voicedeal.blackjack;

import java.util.List;

import org.springframework.stereotype.Component;

import com.voicedeal.card.Card;
import com.voicedeal.card.ShuffledShoe;

/** 판마다 새로 섞은 6덱 카드 순서. 통합 테스트는 정해진 순서로 교체한다. */
@Component
public class BlackjackShoeFactory {

	public List<Card> newShoe() {
		return ShuffledShoe.newShoe(BlackjackRules.DECKS).remainingCards();
	}
}
