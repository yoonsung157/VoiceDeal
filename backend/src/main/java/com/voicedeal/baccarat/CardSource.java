package com.voicedeal.baccarat;

/** 카드 공급원. 실제 게임은 {@link ShuffledShoe}, 테스트는 고정된 순서를 주입한다. */
@FunctionalInterface
public interface CardSource {

	Card draw();
}
