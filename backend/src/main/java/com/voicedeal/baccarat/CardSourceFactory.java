package com.voicedeal.baccarat;

import org.springframework.stereotype.Component;

import com.voicedeal.card.CardSource;
import com.voicedeal.card.ShuffledShoe;

/** 라운드마다 새 카드 공급원을 만든다. 통합 테스트는 고정된 카드 순서로 교체한다. */
@Component
public class CardSourceFactory {

	public CardSource newRound() {
		return ShuffledShoe.newShoe(BaccaratGame.DECKS);
	}
}
