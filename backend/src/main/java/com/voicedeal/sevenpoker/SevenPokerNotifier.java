package com.voicedeal.sevenpoker;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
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
 * 세븐 포커 WebSocket 알림. 연결 주소 {@code /api/seven-poker/ws?roomId=N}은 그 방을, roomId 없이는 로비를 구독한다.
 * 알림에는 카드나 칩을 넣지 않고 "바뀜"만 알린다. 받은 쪽은 HTTP로 최신 상태를 다시 조회한다.
 * 쓰기 트랜잭션 안에서 부르면 커밋된 뒤에만 보내고(롤백되면 보내지 않음), 한 트랜잭션의 같은 방 알림은 한 번만 보낸다.
 * 로비(방 번호 없이 연결한 사람)에는 로비에 보이는 값(방 생김·닫힘, 인원, 판 시작·끝, 방장·이름)이 바뀔 때만 보낸다
 * ({@link #roomChanged}). 베팅·초이스처럼 방 안만 바뀌면 그 방에만 보낸다({@link #handChanged}, 백엔드 점검 2-3).
 * 세 포커 게임(세븐 포커·홀덤·하이로우)이 이 연결 주소를 함께 쓰므로 로비는 게임을 가리지 않고 받는다.
 * 연결은 서버 1대의 메모리에만 있다. 여러 대로 늘리면 서버 사이 전달이 필요하다(PROJECT.md 미정 사항).
 */
@Component
public class SevenPokerNotifier extends TextWebSocketHandler {

	private static final Logger log = LoggerFactory.getLogger(SevenPokerNotifier.class);
	private static final String ROOM_ATTRIBUTE = "sevenPokerRoomId";
	private static final int SEND_TIME_LIMIT_MS = 5000;
	private static final int BUFFER_LIMIT_BYTES = 64 * 1024;

	/** 연결 id → 보내기용 연결. 값의 방 번호는 attributes에 둔다(로비는 없음). */
	private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

	/** 로비에 보이는 값(방 생김·닫힘, 인원, 판 시작·끝, 방장·이름)이 바뀌었음을 그 방과 로비에 알린다. */
	public void roomChanged(long roomId) {
		changed(roomId, true);
	}

	/** 방 안만 바뀌었음(베팅·초이스·선언·자리 비움 등)을 그 방에만 알린다. */
	public void handChanged(long roomId) {
		changed(roomId, false);
	}

	private void changed(long roomId, boolean lobby) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			send(Map.of(roomId, lobby));
			return;
		}
		pendingRooms().merge(roomId, lobby, Boolean::logicalOr);
	}

	/** 방 번호 → 로비에도 보낼지. */
	@SuppressWarnings("unchecked")
	private Map<Long, Boolean> pendingRooms() {
		Object existing = TransactionSynchronizationManager.getResource(this);
		if (existing != null) {
			return (Map<Long, Boolean>) existing;
		}
		Map<Long, Boolean> pending = new LinkedHashMap<>();
		TransactionSynchronizationManager.bindResource(this, pending);
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				TransactionSynchronizationManager.unbindResourceIfPossible(SevenPokerNotifier.this);
				if (status == STATUS_COMMITTED) {
					send(pending);
				}
			}
		});
		return pending;
	}

	/**
	 * 살아 있는지 확인한다. 보내지 못한 연결은 빼고 닫는다. 공유 테이블·채팅 알림처럼 30초마다 부른다(2026-11-11 점검 ㉑:
	 * 예전에는 반쯤 끊긴 연결이 다음 방 변경 알림을 보낼 때까지 남았다). 화면은 "ping"을 방 변경으로 보지 않는다.
	 */
	public void ping() {
		for (WebSocketSession session : sessions.values()) {
			deliver(session, "{\"type\":\"ping\"}");
		}
	}

	private void send(Map<Long, Boolean> rooms) {
		boolean lobby = rooms.containsValue(true);
		for (WebSocketSession session : sessions.values()) {
			Long subscribed = (Long) session.getAttributes().get(ROOM_ATTRIBUTE);
			if (subscribed == null) {
				if (lobby) {
					deliver(session, "{\"type\":\"rooms-changed\"}");
				}
			}
			else if (rooms.containsKey(subscribed)) {
				deliver(session, "{\"type\":\"room-changed\",\"roomId\":" + subscribed + "}");
			}
		}
	}

	/**
	 * 보내지 못한 연결은 빼고 닫는다. 느린 연결이 버퍼(64KB)나 보내기 시간(5초)을 넘으면 decorator가
	 * SessionLimitExceededException(RuntimeException)을 던지는데, 예전에는 이것을 잡지 않아 나머지 연결에 알림이 가지 않았고
	 * 막힌 연결은 열린 채 목록에 남았다(2026-11-11 점검 ④). Spring은 이때 호출한 쪽이 닫기를 기대한다.
	 */
	private void deliver(WebSocketSession session, String payload) {
		try {
			session.sendMessage(new TextMessage(payload));
		} catch (IOException | RuntimeException e) {
			log.debug("seven poker notify failed for {}", session.getId(), e);
			drop(session);
		}
	}

	private void drop(WebSocketSession session) {
		sessions.remove(session.getId());
		try {
			session.close(CloseStatus.SESSION_NOT_RELIABLE);
		} catch (IOException | RuntimeException e) {
			log.debug("seven poker close failed for {}", session.getId(), e);
		}
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) throws IOException {
		String roomParam = session.getUri() == null ? null
				: UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams().getFirst("roomId");
		if (roomParam != null) {
			try {
				session.getAttributes().put(ROOM_ATTRIBUTE, Long.parseLong(roomParam));
			} catch (NumberFormatException e) {
				session.close(CloseStatus.BAD_DATA);
				return;
			}
		}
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

	int connectionCount() {
		return sessions.size();
	}
}
