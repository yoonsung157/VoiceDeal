package com.voicedeal.slot;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/** 스핀마다 릴별 멈출 위치를 고른다. 통합 테스트는 정해진 위치로 교체한다. */
@Component
public class SlotStops {

	private final SecureRandom random = new SecureRandom();

	public int[] next() {
		int[] stops = new int[SlotMachine.REELS];
		for (int i = 0; i < stops.length; i++) {
			stops[i] = random.nextInt(SlotMachine.REEL.size());
		}
		return stops;
	}
}
