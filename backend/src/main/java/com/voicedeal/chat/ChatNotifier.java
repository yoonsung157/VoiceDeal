package com.voicedeal.chat;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 채팅 WebSocket 알림. 연결 주소 {@code /api/chat/ws?channel=baccarat}로 그 채팅방을 구독한다.
 * 알림은 "바뀜"만 알리고 받은 쪽은 HTTP로 최근 메시지를 다시 읽는다(공유 테이블 알림과 같은 방식). 연결은 서버 1대의 메모리에만 있다.
 */
@Component
public class ChatNotifier extends TextWebSocketHandler {

	private static final Logger log = LoggerFactory.getLogger(ChatNotifier.class);
	private static final String CHANNEL_ATTRIBUTE = "chatChannel";
	private static final int SEND_TIME_LIMIT_MS = 5000;
	private static final int BUFFER_LIMIT_BYTES = 64 * 1024;

	private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

	/** 채팅방에 새 메시지가 있거나 지워졌음을 알린다. 쓰기 트랜잭션 안이면 커밋된 뒤에만 보낸다. */
	public void changed(String channel) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			send(Set.of(channel));
			return;
		}
		pending().add(channel);
	}

	@SuppressWarnings("unchecked")
	private Set<String> pending() {
		Object existing = TransactionSynchronizationManager.getResource(this);
		if (existing != null) {
			return (Set<String>) existing;
		}
		Set<String> pending = new LinkedHashSet<>();
		TransactionSynchronizationManager.bindResource(this, pending);
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				TransactionSynchronizationManager.unbindResourceIfPossible(ChatNotifier.this);
				if (status == STATUS_COMMITTED) {
					send(pending);
				}
			}
		});
		return pending;
	}

	private void send(Set<String> channels) {
		for (WebSocketSession session : sessions.values()) {
			Object channel = session.getAttributes().get(CHANNEL_ATTRIBUTE);
			if (channels.contains(channel)) {
				deliver(session, "{\"type\":\"chat-changed\",\"channel\":\"" + channel + "\"}");
			}
		}
	}

	/** 살아 있는지 확인한다. 보내지 못한 연결은 뺀다. */
	public void ping() {
		for (WebSocketSession session : sessions.values()) {
			deliver(session, "{\"type\":\"ping\"}");
		}
	}

	private void deliver(WebSocketSession session, String payload) {
		try {
			session.sendMessage(new TextMessage(payload));
		} catch (IOException | IllegalStateException e) {
			log.debug("chat notify failed for {}", session.getId(), e);
			sessions.remove(session.getId());
		}
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) throws IOException {
		String raw = session.getUri() == null ? null
				: UriComponentsBuilder.fromUri(session.getUri()).build(true).getQueryParams().getFirst("channel");
		String channel = raw == null ? null : ChatService.channel(URLDecoder.decode(raw, StandardCharsets.UTF_8));
		if (channel == null) {
			session.close(CloseStatus.BAD_DATA);
			return;
		}
		session.getAttributes().put(CHANNEL_ATTRIBUTE, channel);
		sessions.put(session.getId(),
				new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_LIMIT_BYTES));
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		sessions.remove(session.getId());
	}

	@Override
	public void handleTransportError(WebSocketSession session, Throwable exception) {
		sessions.remove(session.getId());
	}
}
