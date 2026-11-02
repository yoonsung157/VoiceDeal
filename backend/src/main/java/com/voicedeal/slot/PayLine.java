package com.voicedeal.slot;

/** 당첨을 보는 줄 5개. rows는 릴 1~3에서 이 줄이 지나는 행(0 위, 1 가운데, 2 아래)이다. */
public enum PayLine {
	TOP(0, 0, 0), MIDDLE(1, 1, 1), BOTTOM(2, 2, 2), DIAGONAL_DOWN(0, 1, 2), DIAGONAL_UP(2, 1, 0);

	private final int[] rows;

	PayLine(int... rows) {
		this.rows = rows;
	}

	public int row(int reel) {
		return rows[reel];
	}
}
