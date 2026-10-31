package com.voicedeal.card;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ShuffledShoeTest {

	@ParameterizedTest(name = "{0} decks")
	@ValueSource(ints = { 1, 6, 8 })
	void containsOneCopyOfEveryCardPerDeck(int decks) {
		ShuffledShoe shoe = ShuffledShoe.newShoe(decks);
		assertThat(shoe.remaining()).isEqualTo(decks * 52);

		Map<Card, Integer> counts = new HashMap<>();
		for (int i = 0; i < decks * 52; i++) {
			counts.merge(shoe.draw(), 1, Integer::sum);
		}

		assertThat(counts).hasSize(52);
		assertThat(counts.values()).allMatch(count -> count == decks);
		assertThatThrownBy(shoe::draw).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void shuffleDependsOnRandomSource() {
		StringBuilder a = new StringBuilder();
		StringBuilder b = new StringBuilder();
		ShuffledShoe first = ShuffledShoe.newShoe(8, new Random(1));
		ShuffledShoe second = ShuffledShoe.newShoe(8, new Random(2));
		for (int i = 0; i < 20; i++) {
			a.append(first.draw());
			b.append(second.draw());
		}

		assertThat(a.toString()).isNotEqualTo(b.toString());
	}

	@Test
	void rejectsEmptyShoe() {
		assertThatThrownBy(() -> ShuffledShoe.newShoe(0)).isInstanceOf(IllegalArgumentException.class);
	}
}
