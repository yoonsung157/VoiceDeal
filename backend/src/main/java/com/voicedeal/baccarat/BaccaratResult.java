package com.voicedeal.baccarat;

import java.util.List;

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
