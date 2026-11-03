package com.voicedeal.squeeze;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.voicedeal.baccarat.BaccaratResult;
import com.voicedeal.baccarat.BaccaratSide;
import com.voicedeal.card.Card;
import com.voicedeal.card.Rank;
import com.voicedeal.card.Suit;

class SqueezeCardTest {

	private static final Card C = new Card(Suit.SPADES, Rank.TWO);

	private static BaccaratResult cards(int player, int banker) {
		return new BaccaratResult(java.util.Collections.nCopies(player, C), java.util.Collections.nCopies(banker, C), 4, 4,
				BaccaratSide.TIE);
	}

	@Test
	void playerAndBankerSqueezeTheirOwnLastCard() {
		assertThat(SqueezeCard.baccarat(BaccaratSide.PLAYER, cards(2, 2))).isEqualTo(new SqueezeCard.Target("PLAYER", 1));
		assertThat(SqueezeCard.baccarat(BaccaratSide.PLAYER, cards(3, 2))).isEqualTo(new SqueezeCard.Target("PLAYER", 2));
		assertThat(SqueezeCard.baccarat(BaccaratSide.BANKER, cards(3, 3))).isEqualTo(new SqueezeCard.Target("BANKER", 2));
		assertThat(SqueezeCard.baccarat(BaccaratSide.BANKER, cards(3, 2))).isEqualTo(new SqueezeCard.Target("BANKER", 1));
	}

	@Test
	void tieSqueezesTheLastDealtCard() {
		assertThat(SqueezeCard.baccarat(BaccaratSide.TIE, cards(2, 2))).isEqualTo(new SqueezeCard.Target("BANKER", 1));
		assertThat(SqueezeCard.baccarat(BaccaratSide.TIE, cards(3, 2))).isEqualTo(new SqueezeCard.Target("PLAYER", 2));
		assertThat(SqueezeCard.baccarat(BaccaratSide.TIE, cards(3, 3))).isEqualTo(new SqueezeCard.Target("BANKER", 2));
		assertThat(SqueezeCard.baccarat(BaccaratSide.TIE, cards(2, 3))).isEqualTo(new SqueezeCard.Target("BANKER", 2));
	}

	@Test
	void dragonTigerSqueezesTheBiggerSideOrTiger() {
		assertThat(SqueezeCard.dragonTiger(1_000, 0)).isEqualTo(new SqueezeCard.Target("DRAGON", 0));
		assertThat(SqueezeCard.dragonTiger(0, 500)).isEqualTo(new SqueezeCard.Target("TIGER", 0));
		assertThat(SqueezeCard.dragonTiger(500, 500)).isEqualTo(new SqueezeCard.Target("TIGER", 0));
		assertThat(SqueezeCard.dragonTiger(0, 0)).isEqualTo(new SqueezeCard.Target("TIGER", 0));
		assertThat(List.of(SqueezeCard.dragonTiger(2_000, 1_000).side())).containsExactly("DRAGON");
	}
}
