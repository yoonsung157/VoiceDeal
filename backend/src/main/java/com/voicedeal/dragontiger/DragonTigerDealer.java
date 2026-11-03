package com.voicedeal.dragontiger;

import org.springframework.stereotype.Component;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;
import com.voicedeal.card.ShuffledShoe;

/** 판마다 새 8덱 슈에서 드래곤·타이거 순서로 한 장씩 뽑는다. 통합 테스트는 고정된 카드로 교체한다. */
@Component
public class DragonTigerDealer {

	/** [드래곤 카드, 타이거 카드] */
	public Card[] deal() {
		CardSource shoe = ShuffledShoe.newShoe(DragonTigerGame.DECKS);
		return new Card[] { shoe.draw(), shoe.draw() };
	}
}
