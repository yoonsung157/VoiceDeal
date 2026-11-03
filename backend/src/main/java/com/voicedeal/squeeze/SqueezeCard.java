package com.voicedeal.squeeze;

import com.voicedeal.baccarat.BaccaratResult;
import com.voicedeal.baccarat.BaccaratSide;

/**
 * 직접 조일 카드 한 장을 고른다(2026-11-04 사용자 결정: 내가 건 쪽의 마지막 카드만 조이고 나머지는 자동으로 연다).
 * 타이에만 걸었으면 그 판에서 마지막으로 나온 카드, 드래곤타이거 양쪽에 걸었으면 더 많이 건 쪽(같으면 나중에 나온 타이거)이다.
 */
public final class SqueezeCard {

	/** side는 PLAYER·BANKER·DRAGON·TIGER, index는 그쪽 카드 중 몇 번째(0부터)인지다. */
	public record Target(String side, int index) {
	}

	private SqueezeCard() {
	}

	public static Target baccarat(BaccaratSide bet, BaccaratResult result) {
		int player = result.playerCards().size();
		int banker = result.bankerCards().size();
		return switch (bet) {
			case PLAYER -> new Target("PLAYER", player - 1);
			case BANKER -> new Target("BANKER", banker - 1);
			// 배분 순서: 플레이어 → 뱅커 → 플레이어 → 뱅커 → (플레이어 세 번째) → (뱅커 세 번째).
			case TIE -> banker == 3 || player == 2 ? new Target("BANKER", banker - 1) : new Target("PLAYER", 2);
		};
	}

	public static Target dragonTiger(long dragonStake, long tigerStake) {
		return dragonStake > tigerStake ? new Target("DRAGON", 0) : new Target("TIGER", 0);
	}
}
