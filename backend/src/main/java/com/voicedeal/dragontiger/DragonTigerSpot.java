package com.voicedeal.dragontiger;

/** 드래곤 타이거 베팅 자리 4개. bets.target에는 DT_<이름>으로 저장한다(20자 제한). */
public enum DragonTigerSpot {
	DRAGON, TIGER, TIE, SUITED_TIE;

	public String target() {
		return "DT_" + name();
	}

	/**
	 * 원금 포함 지급액. 드래곤·타이거 1:1(타이면 절반 반환), 타이 8:1, 같은 무늬 타이 50:1.
	 * 금액이 100칩 단위라 절반도 정수다.
	 */
	public long payout(long stake, DragonTigerGame.Winner winner, boolean suitedTie) {
		return switch (this) {
			case DRAGON -> winner == DragonTigerGame.Winner.DRAGON ? stake * 2
					: winner == DragonTigerGame.Winner.TIE ? stake / 2 : 0;
			case TIGER -> winner == DragonTigerGame.Winner.TIGER ? stake * 2
					: winner == DragonTigerGame.Winner.TIE ? stake / 2 : 0;
			case TIE -> winner == DragonTigerGame.Winner.TIE ? stake * 9 : 0;
			case SUITED_TIE -> suitedTie ? stake * 51 : 0;
		};
	}
}
