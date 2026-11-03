package com.voicedeal.ultimateholdem;

import java.util.List;

import org.springframework.stereotype.Component;

import com.voicedeal.card.Card;
import com.voicedeal.card.ShuffledShoe;

/**
 * 판마다 새로 섞은 1덱 52장 순서. 앞 9장을 플레이어·딜러 번갈아 2장씩(0·2 플레이어, 1·3 딜러), 보드 5장(4~8) 순서로 쓴다.
 * 통합 테스트는 정해진 순서로 교체한다.
 */
@Component
public class UltimateHoldemDeckFactory {

	public List<Card> newDeck() {
		return ShuffledShoe.newShoe(1).remainingCards();
	}
}
