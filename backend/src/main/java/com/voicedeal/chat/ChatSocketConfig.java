package com.voicedeal.chat;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** 채팅 알림 WebSocket 주소. /api 아래라 로그인 검사와 프록시를 공유 테이블 알림처럼 그대로 탄다. */
@Configuration
@EnableWebSocket
@Profile("!skeleton")
public class ChatSocketConfig implements WebSocketConfigurer {

	static final String PATH = "/api/chat/ws";

	private final ChatNotifier notifier;

	public ChatSocketConfig(ChatNotifier notifier) {
		this.notifier = notifier;
	}

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		registry.addHandler(notifier, PATH);
	}
}
