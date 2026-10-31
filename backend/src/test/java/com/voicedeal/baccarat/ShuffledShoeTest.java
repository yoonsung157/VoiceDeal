package com.voicedeal.baccarat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

class ShuffledShoeTest {

	@Test
	void containsEightCopiesOfEveryCard() {
		ShuffledShoe shoe = ShuffledShoe.newShoe();
		assertThat(shoe.remaining()).isEqualTo(416);

		Map<Card, Integer> counts = new HashMap<>();
		for (int i = 0; i < 416; i++) {
			counts.merge(shoe.draw(), 1, Integer::sum);
		}

		assertThat(counts).hasSize(52);
		assertThat(counts.values()).allMatch(count -> count == ShuffledShoe.DECKS);
		assertThatThrownBy(shoe::draw).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void shuffleDependsOnRandomSource() {
		StringBuilder a = new StringBuilder();
		StringBuilder b = new StringBuilder();
		ShuffledShoe first = ShuffledShoe.newShoe(new Random(1));
		ShuffledShoe second = ShuffledShoe.newShoe(new Random(2));
		for (int i = 0; i < 20; i++) {
			a.append(first.draw());
			b.append(second.draw());
		}

		assertThat(a.toString()).isNotEqualTo(b.toString());
	}

	@Test
	void playsFullRoundFromRealShoe() {
		BaccaratResult result = BaccaratGame.play(ShuffledShoe.newShoe());

		assertThat(result.playerCards()).hasSizeBetween(2, 3);
		assertThat(result.bankerCards()).hasSizeBetween(2, 3);
		assertThat(result.playerScore()).isBetween(0, 9);
		assertThat(result.bankerScore()).isBetween(0, 9);
	}
}
