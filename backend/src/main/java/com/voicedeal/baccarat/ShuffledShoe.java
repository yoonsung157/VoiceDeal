package com.voicedeal.baccarat;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** 라운드마다 새로 만드는 8덱 슈. 여러 라운드에 걸친 슈 상태는 유지하지 않는다. */
public final class ShuffledShoe implements CardSource {

	public static final int DECKS = 8;

	private final List<Card> cards;
	private int next;

	private ShuffledShoe(List<Card> cards) {
		this.cards = cards;
	}

	public static ShuffledShoe newShoe() {
		return newShoe(new SecureRandom());
	}

	/** Collections.shuffle은 Fisher–Yates 셔플이며, 편향 없는 결과를 위해 암호학적 난수를 넘긴다. */
	static ShuffledShoe newShoe(Random random) {
		List<Card> cards = new ArrayList<>(DECKS * 52);
		for (int deck = 0; deck < DECKS; deck++) {
			for (Suit suit : Suit.values()) {
				for (Rank rank : Rank.values()) {
					cards.add(new Card(suit, rank));
				}
			}
		}
		Collections.shuffle(cards, random);
		return new ShuffledShoe(cards);
	}

	@Override
	public Card draw() {
		if (next >= cards.size()) {
			throw new IllegalStateException("shoe is empty");
		}
		return cards.get(next++);
	}

	public int remaining() {
		return cards.size() - next;
	}
}
