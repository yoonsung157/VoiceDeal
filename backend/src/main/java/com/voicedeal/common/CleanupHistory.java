package com.voicedeal.common;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 정리 작업({@link RecordCleanup}, 채팅 정리)이 마지막으로 돈 시각과 지운 개수. 관리자 대시보드가 정리가 실제로 도는지 보는 데 쓴다.
 * 메모리에만 두므로 앱을 다시 켜면 비고, 첫 정리(켜고 1~2분 뒤)부터 다시 찬다.
 */
@Component
public class CleanupHistory {

	/** at은 마지막으로 돈 시각, count는 그때 지운(비운) 개수다. 0개여도 돈 것은 남긴다. */
	public record Entry(String label, String at, int count) {
	}

	private final Map<String, Entry> entries = new LinkedHashMap<>();
	private final Clock clock;

	@Autowired
	public CleanupHistory() {
		this(Clock.systemUTC());
	}

	CleanupHistory(Clock clock) {
		this.clock = clock;
	}

	public synchronized void record(String label, int count) {
		entries.put(label, new Entry(label, Instant.now(clock).toString(), count));
	}

	public synchronized List<Entry> entries() {
		return new ArrayList<>(entries.values());
	}
}
