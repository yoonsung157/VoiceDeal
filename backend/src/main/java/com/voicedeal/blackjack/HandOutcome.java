package com.voicedeal.blackjack;

/** 손 하나의 결과. BLACKJACK은 처음 두 장 21(스플릿 손 제외)로 3:2를 받는 승리이며 DB에는 WIN으로 저장한다. */
public enum HandOutcome {
	BLACKJACK, WIN, LOSE, PUSH
}
