package com.voicedeal.livetable;

import java.io.IOException;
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
 * 공유 테이블 WebSocket 알림. 연결 주소 {@code /api/live-tables/ws?game=BACCARAT}로 그 테이블을 구독한다.
 * 알림은 "바뀜"만 알리고 받은 쪽은 HTTP로 최신 상태를 다시 읽는다(세븐 포커 알림과 같은 방식).
 * 테이블마다 열린 연결 수가 "보는 사람 수"이며, 0명이면 판이 끝난 뒤 쉬게 한다. 끊긴 연결은 30초마다 보내는 ping이 실패하면 뺀다.
 * 연결은 서버 1대의 메모리에만 있다.
 */
@Component
public class LiveTableNotifier extends TextWebSocketHandler {

	private static final Logger log = LoggerFactory.getLogger(LiveTableNotifier.class);
	private static final String GAME_ATTRIBUTE = "liveTableGame";
	private static final Set<String> GAMES = Set.of("BACCARAT", "DRAGON_TIGER", "CRASH", "RACCOON_RACE");
	private static final int SEND_TIME_LIMIT_MS = 5000;
	private static final int BUFFER_LIMIT_BYTES = 64 * 1024;

	private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

	/** 테이블 상태가 바뀌었음을 알린다. 쓰기 트랜잭션 안이면 커밋된 뒤에만, 같은 테이블은 한 번만 보낸다. */
	public void tableChanged(String gameType) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			send(Set.of(gameType));
			return;
		}
		pending().add(gameType);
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
				TransactionSynchronizationManager.unbindResourceIfPossible(LiveTableNotifier.this);
				if (status == STATUS_COMMITTED) {
					send(pending);
				}
			}
		});
		return pending;
	}

	private void send(Set<String> games) {
		for (WebSocketSession session : sessions.values()) {
			Object game = session.getAttributes().get(GAME_ATTRIBUTE);
			if (games.contains(game)) {
				deliver(session, "{\"type\":\"table-changed\",\"game\":\"" + game + "\"}");
			}
		}
	}

	/** 살아 있는지 확인한다. 보내지 못한 연결은 뺀다. */
	public void ping() {
		for (WebSocketSession session : sessions.values()) {
			deliver(session, "{\"type\":\"ping\"}");
		}
	}

	/**
	 * 보내지 못한 연결은 빼고 닫는다. 느린 연결이 버퍼(64KB)나 보내기 시간(5초)을 넘으면 decorator가
	 * SessionLimitExceededException(RuntimeException)을 던지는데, 예전에는 이것을 잡지 않아 나머지 연결에 알림이 가지 않았고
	 * 막힌 연결이 열린 채 "보는 사람 수"에 계속 남았다(2026-11-11 점검 ④). Spring은 이때 호출한 쪽이 닫기를 기대한다.
	 */
	private void deliver(WebSocketSession session, String payload) {
		try {
			session.sendMessage(new TextMessage(payload));
		} catch (IOException | RuntimeException e) {
			log.debug("live table notify failed for {}", session.getId(), e);
			drop(session);
		}
	}

	private void drop(WebSocketSession session) {
		sessions.remove(session.getId());
		try {
			session.close(CloseStatus.SESSION_NOT_RELIABLE);
		} catch (IOException | RuntimeException e) {
			log.debug("live table close failed for {}", session.getId(), e);
		}
	}

	/** 그 테이블을 보고 있는 연결 수. */
	public int watchers(String gameType) {
		int count = 0;
		for (WebSocketSession session : sessions.values()) {
			if (gameType.equals(session.getAttributes().get(GAME_ATTRIBUTE)) && session.isOpen()) {
				count++;
			}
		}
		return count;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) throws IOException {
		String game = session.getUri() == null ? null
				: UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams().getFirst("game");
		if (game == null || !GAMES.contains(game)) {
			session.close(CloseStatus.BAD_DATA);
			return;
		}
		session.getAttributes().put(GAME_ATTRIBUTE, game);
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
