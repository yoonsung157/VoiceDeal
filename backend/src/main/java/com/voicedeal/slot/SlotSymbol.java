package com.voicedeal.slot;

/** 릴 그림과 한 줄 배당(원금 포함, 한 줄 금액의 배수). 너구리(WILD)는 다른 모든 그림을 대신한다. */
public enum SlotSymbol {
	CHERRY(5), LEMON(10), BELL(20), BAR(40), SEVEN(100), WILD(200);

	private final int linePay;

	SlotSymbol(int linePay) {
		this.linePay = linePay;
	}

	public int linePay() {
		return linePay;
	}
}
