package com.voicedeal.baccarat;

import java.util.List;

import com.voicedeal.card.Card;

public record BaccaratResult(
		List<Card> playerCards,
		List<Card> bankerCards,
		int playerScore,
		int bankerScore,
		BaccaratSide winner) {

	public BaccaratResult {
		playerCards = List.copyOf(playerCards);
		bankerCards = List.copyOf(bankerCards);
	}
}
