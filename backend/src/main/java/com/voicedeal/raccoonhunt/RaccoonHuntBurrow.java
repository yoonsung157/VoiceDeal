package com.voicedeal.raccoonhunt;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/** 너구리가 들어갈 동굴과 나올 동굴을 서로 따로 무작위로 정한다. 통합 테스트는 정해진 동굴로 교체한다. */
@Component
public class RaccoonHuntBurrow {

	private final SecureRandom random = new SecureRandom();

	/** [들어간 동굴, 나온 동굴], 각각 1~3 */
	public int[] run() {
		return new int[] { random.nextInt(RaccoonHuntGame.CAVES) + 1, random.nextInt(RaccoonHuntGame.CAVES) + 1 };
	}
}
