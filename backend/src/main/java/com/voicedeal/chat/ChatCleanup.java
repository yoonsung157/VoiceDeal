package com.voicedeal.chat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.voicedeal.common.CleanupHistory;

/** 한 시간마다 하루 지난 채팅을 지운다(서버를 켜고 1분 뒤 처음). 통합 테스트는 공유 테이블 스케줄러처럼 끈다. */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.live-tables.scheduler", havingValue = "true", matchIfMissing = true)
public class ChatCleanup {

	private static final Logger log = LoggerFactory.getLogger(ChatCleanup.class);

	static final String LABEL = "하루 지난 채팅";

	private final ChatService chat;
	private final CleanupHistory history;

	public ChatCleanup(ChatService chat, CleanupHistory history) {
		this.chat = chat;
		this.history = history;
	}

	@Scheduled(initialDelay = 60_000, fixedDelay = 3_600_000)
	public void purge() {
		int removed = chat.purge();
		history.record(LABEL, removed);
		if (removed > 0) {
			log.info("{} {}개를 지웠습니다.", LABEL, removed);
		}
	}
}
