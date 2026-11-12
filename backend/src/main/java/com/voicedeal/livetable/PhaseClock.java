package com.voicedeal.livetable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 공유 테이블 스케줄러가 DB를 덜 보게 하는 메모리 기억. 단계와 끝 시각의 기준은 언제나 DB이고, 여기에는 "다음에 언제 볼지"만 둔다.
 * 쉬는 중(IDLE)이면 보는 사람이 생길 때까지, 끝 시각이 있는 단계면 그 시각까지 DB를 보지 않는다.
 * 단계를 바꾸는 것은 스케줄러뿐이라(서비스의 close·settle·start·advance 등) 그 사이에 DB 단계가 혼자 바뀌지 않는다.
 * 서버를 다시 켜면 기억이 비어 처음 한 번 DB를 읽고 이어 간다.
 */
public final class PhaseClock {

	private record Next(boolean idle, long atNanos) {
	}

	private final Map<String, Next> next = new ConcurrentHashMap<>();

	/** 지금 DB를 볼 차례인지. */
	public boolean due(String gameType, int watchers) {
		Next n = next.get(gameType);
		if (n == null) {
			return true;
		}
		if (n.idle()) {
			return watchers > 0;
		}
		return System.nanoTime() - n.atNanos() >= 0;
	}

	/**
	 * DB에서 읽은 단계를 기억한다. 단계를 넘겼으면(acted) 다음 틱에 새 단계를 다시 읽는다.
	 * remainingSeconds는 지금 단계가 끝날 때까지 남은 초(DB 시각 기준, 끝 시각이 없으면 null)다.
	 */
	public void seen(String gameType, String phase, Double remainingSeconds, boolean acted) {
		long now = System.nanoTime();
		if (acted) {
			next.put(gameType, new Next(false, now));
		}
		else if ("IDLE".equals(phase)) {
			next.put(gameType, new Next(true, now));
		}
		else if (remainingSeconds == null) {
			next.put(gameType, new Next(false, now));
		}
		else {
			next.put(gameType, new Next(false, now + (long) (Math.max(0, remainingSeconds) * 1_000_000_000L)));
		}
	}

	/** 실패하면 기억을 버려 다음 틱에 DB를 다시 읽는다. */
	public void forget(String gameType) {
		next.remove(gameType);
	}
}
