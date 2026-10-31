package com.voicedeal.card;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** 저장해 둔 카드 순서를 이어서 내주는 공급원. 다음 요청을 위해 남은 카드를 다시 꺼낼 수 있다. */
public final class CardStack implements CardSource {

	private final Deque<Card> cards;

	public CardStack(List<Card> cards) {
		this.cards = new ArrayDeque<>(cards);
	}

	@Override
	public Card draw() {
		Card card = cards.poll();
		if (card == null) {
			throw new IllegalStateException("shoe is empty");
		}
		return card;
	}

	public List<Card> remaining() {
		return List.copyOf(cards);
	}
}
