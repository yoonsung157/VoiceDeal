package com.voicedeal.baccarat;

import java.util.ArrayList;
import java.util.List;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardSource;

/** 표준 바카라(펀토 방코) 점수·내추럴·세 번째 카드 규칙. */
public final class BaccaratGame {

	/** 8덱 슈. 공유 테이블은 슈를 판마다 이어 쓰고 1/5 아래로 남으면 새로 섞는다(LiveTableService). */
	public static final int DECKS = 8;

	private BaccaratGame() {
	}

	public static BaccaratResult play(CardSource source) {
		List<Card> player = new ArrayList<>(3);
		List<Card> banker = new ArrayList<>(3);
		// 플레이어 → 뱅커 → 플레이어 → 뱅커 순으로 배분한다.
		player.add(source.draw());
		banker.add(source.draw());
		player.add(source.draw());
		banker.add(source.draw());

		int playerScore = score(player);
		int bankerScore = score(banker);
		boolean natural = playerScore >= 8 || bankerScore >= 8;
		if (!natural) {
			Card playerThird = null;
			if (playerScore <= 5) {
				playerThird = source.draw();
				player.add(playerThird);
			}
			if (bankerDraws(bankerScore, playerThird)) {
				banker.add(source.draw());
			}
			playerScore = score(player);
			bankerScore = score(banker);
		}

		return new BaccaratResult(player, banker, playerScore, bankerScore, winner(playerScore, bankerScore));
	}

	/** 바카라 점수: A=1, 2~9는 숫자 그대로, 10·J·Q·K=0. */
	static int points(Card card) {
		return card.rank().value() % 10;
	}

	public static int score(List<Card> cards) {
		int sum = 0;
		for (Card card : cards) {
			sum += points(card);
		}
		return sum % 10;
	}

	/** playerThird가 null이면 플레이어가 스탠드한 경우다. */
	static boolean bankerDraws(int bankerScore, Card playerThird) {
		if (playerThird == null) {
			return bankerScore <= 5;
		}
		int p = points(playerThird);
		return switch (bankerScore) {
			case 0, 1, 2 -> true;
			case 3 -> p != 8;
			case 4 -> p >= 2 && p <= 7;
			case 5 -> p >= 4 && p <= 7;
			case 6 -> p == 6 || p == 7;
			default -> false;
		};
	}

	private static BaccaratSide winner(int playerScore, int bankerScore) {
		if (playerScore > bankerScore) {
			return BaccaratSide.PLAYER;
		}
		if (bankerScore > playerScore) {
			return BaccaratSide.BANKER;
		}
		return BaccaratSide.TIE;
	}
}
