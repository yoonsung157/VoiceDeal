package com.voicedeal.sicbo;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/** 판마다 주사위 세 개를 굴린다. 통합 테스트는 정해진 눈으로 교체한다. */
@Component
public class SicBoDice {

	private final SecureRandom random = new SecureRandom();

	public int[] next() {
		int[] dice = new int[SicBoGame.DICE];
		for (int i = 0; i < dice.length; i++) {
			dice[i] = random.nextInt(6) + 1;
		}
		return dice;
	}
}
