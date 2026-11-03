package com.voicedeal.chat;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 30초마다 채팅 WebSocket에 ping을 보내 끊긴 연결을 뺀다. 통합 테스트는 공유 테이블 스케줄러처럼 끈다. */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.live-tables.scheduler", havingValue = "true", matchIfMissing = true)
public class ChatPing {

	private final ChatNotifier notifier;

	public ChatPing(ChatNotifier notifier) {
		this.notifier = notifier;
	}

	@Scheduled(fixedDelay = 30_000)
	public void ping() {
		notifier.ping();
	}
}
