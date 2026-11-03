package com.voicedeal.livetable;

import java.util.List;

import org.springframework.stereotype.Component;

import com.voicedeal.card.Card;
import com.voicedeal.card.ShuffledShoe;

/** 새로 섞은 슈 전체(나올 순서). 통합 테스트는 정해 둔 순서로 바꿔 끼운다. */
@Component
public class LiveShoeFactory {

	public List<Card> newShoe(int decks) {
		return ShuffledShoe.newShoe(decks).remainingCards();
	}
}
