package com.voicedeal.sevenpoker;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * 세븐 포커 알림 WebSocket 주소. /api 아래라 로그인 검사(Spring Security)와 Caddy·Vite 프록시를 그대로 탄다.
 * 허용 출처는 기본값(같은 출처만)이다.
 */
@Configuration
@EnableWebSocket
@Profile("!skeleton")
public class SevenPokerSocketConfig implements WebSocketConfigurer {

	static final String PATH = "/api/seven-poker/ws";

	private final SevenPokerNotifier notifier;

	public SevenPokerSocketConfig(SevenPokerNotifier notifier) {
		this.notifier = notifier;
	}

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		registry.addHandler(notifier, PATH);
	}
}
