package com.voicedeal.hilo;

/** 히든 베팅이 끝난 뒤 남은 사람이 모두 동시에 고르는 선언. 스윙은 하이·로우를 모두 혼자 이겨야 받는다. */
public enum Declaration {
	HIGH, LOW, SWING;

	boolean high() {
		return this == HIGH || this == SWING;
	}

	boolean low() {
		return this == LOW || this == SWING;
	}
}
