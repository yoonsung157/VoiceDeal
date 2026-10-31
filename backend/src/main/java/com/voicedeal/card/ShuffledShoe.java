package com.voicedeal.card;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** 라운드마다 새로 만드는 슈. 덱 수는 게임이 정하며 여러 라운드에 걸친 슈 상태는 유지하지 않는다. */
public final class ShuffledShoe implements CardSource {

	private final List<Card> cards;
	private int next;

	private ShuffledShoe(List<Card> cards) {
		this.cards = cards;
	}

	public static ShuffledShoe newShoe(int decks) {
		return newShoe(decks, new SecureRandom());
	}

	/** Collections.shuffle은 Fisher–Yates 셔플이며, 편향 없는 결과를 위해 암호학적 난수를 넘긴다. */
	static ShuffledShoe newShoe(int decks, Random random) {
		if (decks < 1) {
			throw new IllegalArgumentException("decks: " + decks);
		}
		List<Card> cards = new ArrayList<>(decks * 52);
		for (int deck = 0; deck < decks; deck++) {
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

	/** 아직 나오지 않은 카드를 나올 순서대로 돌려준다. 여러 요청에 걸친 판은 이 목록을 저장해 이어 쓴다. */
	public List<Card> remainingCards() {
		return List.copyOf(cards.subList(next, cards.size()));
	}
}
