package com.voicedeal.roulette;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/** 판마다 결과 숫자를 고른다. 통합 테스트는 정해진 숫자로 교체한다. */
@Component
public class RouletteNumbers {

	private final SecureRandom random = new SecureRandom();

	public int next() {
		return random.nextInt(RouletteWheel.POCKETS);
	}
}
