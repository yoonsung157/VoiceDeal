package com.voicedeal.squeeze;

import org.springframework.stereotype.Component;

import com.voicedeal.card.CardSource;
import com.voicedeal.card.ShuffledShoe;

/** 스퀴즈 게임은 판마다 8덱을 새로 섞는다(혼자 하는 판이라 슈를 이어 쓰지 않는다). 통합 테스트는 정해진 카드 순서로 교체한다. */
@Component
public class SqueezeDeck {

	public static final int DECKS = 8;

	public CardSource shuffle() {
		return ShuffledShoe.newShoe(DECKS);
	}
}
