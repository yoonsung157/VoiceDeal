package com.voicedeal.livetable;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** 공유 테이블 알림 WebSocket 주소. /api 아래라 로그인 검사와 프록시를 세븐 포커 알림처럼 그대로 탄다. */
@Configuration
@EnableWebSocket
@Profile("!skeleton")
public class LiveTableSocketConfig implements WebSocketConfigurer {

	static final String PATH = "/api/live-tables/ws";

	private final LiveTableNotifier notifier;

	public LiveTableSocketConfig(LiveTableNotifier notifier) {
		this.notifier = notifier;
	}

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		registry.addHandler(notifier, PATH);
	}
}
