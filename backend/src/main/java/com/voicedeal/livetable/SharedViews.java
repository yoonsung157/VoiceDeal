package com.voicedeal.livetable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 공유 테이블 조회에서 모든 사람에게 같은 부분(자리별 합계, 슈 기록, 결과, 크래시·경주 기록과 참가자 목록)을 잠깐 기억한다.
 * 알림을 받은 화면들이 한꺼번에 다시 조회해도 공통 부분은 한 번만 읽게 한다. 사람마다 다른 부분(잔액, 내 베팅)은 기억하지 않는다.
 *
 * 기억한 값은 ① 판·단계 같은 열쇠가 같고 ② 그 뒤로 테이블에 커밋된 변화가 없고({@link LiveTableNotifier#version})
 * ③ {@code voicedeal.live-tables.view-cache-ms}(기본 0.5초)가 지나지 않았을 때만 쓴다. 걸기·취소가 커밋되면 버전이 오르므로
 * 자기가 방금 건 것이 자기 응답에 빠지는 일은 없다. 0이면 기억하지 않는다.
 */
@Component
public class SharedViews {

	private record Entry(Object key, long version, long loadedAt, Object value) {
	}

	private final LiveTableNotifier notifier;
	private final long ttlNanos;
	private final Map<String, Entry> entries = new ConcurrentHashMap<>();

	public SharedViews(LiveTableNotifier notifier, @Value("${voicedeal.live-tables.view-cache-ms:500}") long ttlMs) {
		this.notifier = notifier;
		this.ttlNanos = ttlMs * 1_000_000;
	}

	/** 그 테이블의 공통 부분. 기억한 값이 맞지 않으면 loader로 읽는다(읽기 전에 버전을 잡아 두어 읽는 사이의 변화는 다음에 다시 읽음). */
	@SuppressWarnings("unchecked")
	public <V> V get(String gameType, Object key, Supplier<V> loader) {
		long version = notifier.version(gameType);
		long now = System.nanoTime();
		Entry entry = entries.get(gameType);
		if (entry != null && entry.version() == version && entry.key().equals(key) && now - entry.loadedAt() < ttlNanos) {
			return (V) entry.value();
		}
		V value = loader.get();
		if (ttlNanos > 0) {
			entries.put(gameType, new Entry(key, version, now, value));
		}
		return value;
	}
}
