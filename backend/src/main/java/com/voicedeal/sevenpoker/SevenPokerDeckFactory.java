package com.voicedeal.sevenpoker;

import java.util.List;

import org.springframework.stereotype.Component;

import com.voicedeal.card.Card;
import com.voicedeal.card.ShuffledShoe;

/** 판마다 새로 섞은 52장 1덱. 통합 테스트는 정해진 순서로 교체한다. */
@Component
public class SevenPokerDeckFactory {

	public List<Card> newDeck() {
		return ShuffledShoe.newShoe(SevenPokerRules.DECKS).remainingCards();
	}
}
