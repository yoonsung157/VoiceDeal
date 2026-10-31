package com.voicedeal.baccarat;

/** 베팅 결과. DB의 bets.outcome 값 중 정산에서 쓰는 것만 둔다(VOID는 무효 처리용). */
public enum BetOutcome {
	WIN, LOSE, PUSH
}
