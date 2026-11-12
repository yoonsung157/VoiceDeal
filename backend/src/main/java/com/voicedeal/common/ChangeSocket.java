package com.voicedeal.common;

import java.io.IOException;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * "바뀜"만 알리는 WebSocket 알림의 공통 부분(공유 테이블·채팅·포커). 받은 화면은 HTTP로 최신 상태를 다시 읽는다.
 * 연결 등록·해제, 보내기, 보내지 못한 연결 빼고 닫기, 30초 ping, 쓰기 트랜잭션이 커밋된 뒤에만 보내기를 여기서 한다.
 * 예전에는 세 알림 클래스가 이 코드를 각자 가지고 있어 보내기 실패 처리(2026-11-11 점검 ④)를 세 곳에 똑같이 고쳐야 했다
 * (2026-11-12 백엔드 점검 3-6). 하위 클래스는 "누가 무엇을 구독하는지"({@link #subscribe})와
 * "커밋된 변화를 누구에게 보낼지"({@link #committed})만 정한다. 연결은 서버 1대의 메모리에만 있다.
 *
 * @param <P> 한 트랜잭션 동안 모아 두는 변화(채널 집합, 방 번호 표 등)
 */
public abstract class ChangeSocket<P> extends TextWebSocketHandler {

	private static final int SEND_TIME_LIMIT_MS = 5000;
	private static final int BUFFER_LIMIT_BYTES = 64 * 1024;
	private static final String PING = "{\"type\":\"ping\"}";

	protected final Logger log = LoggerFactory.getLogger(getClass());
	private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

	/** 연결 주소를 보고 구독 정보를 session attributes에 적는다. false면 BAD_DATA로 닫고 등록하지 않는다. */
	protected abstract boolean subscribe(WebSocketSession session);

	/** 커밋된(또는 트랜잭션 밖에서 바로 생긴) 변화를 보낸다. */
	protected abstract void committed(P changes);

	/**
	 * 쓰기 트랜잭션 안이면 이 트랜잭션에서 모아 두는 변화를 돌려준다(처음이면 create로 만들고, 커밋되면 {@link #committed}를 부른다.
	 * 롤백되면 보내지 않는다). 트랜잭션 밖이면 null이며, 호출한 쪽이 바로 {@link #committed}를 부른다.
	 */
	@SuppressWarnings("unchecked")
	protected final P pending(Supplier<P> create) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			return null;
		}
		Object existing = TransactionSynchronizationManager.getResource(this);
		if (existing != null) {
			return (P) existing;
		}
		P pending = create.get();
		TransactionSynchronizationManager.bindResource(this, pending);
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				TransactionSynchronizationManager.unbindResourceIfPossible(ChangeSocket.this);
				if (status == STATUS_COMMITTED) {
					committed(pending);
				}
			}
		});
		return pending;
	}

	/** 지금 등록된 연결(보내기용 decorator). 구독 정보는 각 연결의 attributes에 있다. */
	protected final Collection<WebSocketSession> connections() {
		return sessions.values();
	}

	/** 살아 있는지 확인한다. 보내지 못한 연결은 빼고 닫는다. 화면은 "ping"을 변화로 보지 않는다. */
	public void ping() {
		for (WebSocketSession session : sessions.values()) {
			deliver(session, PING);
		}
	}

	/**
	 * 보내지 못한 연결은 빼고 닫는다. 느린 연결이 버퍼(64KB)나 보내기 시간(5초)을 넘으면 decorator가
	 * SessionLimitExceededException(RuntimeException)을 던지는데, 예전에는 이것을 잡지 않아 나머지 연결에 알림이 가지 않았고
	 * 막힌 연결은 열린 채 목록에 남았다(2026-11-11 점검 ④). Spring은 이때 호출한 쪽이 닫기를 기대한다.
	 */
	protected final void deliver(WebSocketSession session, String payload) {
		try {
			session.sendMessage(new TextMessage(payload));
		} catch (IOException | RuntimeException e) {
			log.debug("notify failed for {}", session.getId(), e);
			drop(session);
		}
	}

	private void drop(WebSocketSession session) {
		sessions.remove(session.getId());
		try {
			session.close(CloseStatus.SESSION_NOT_RELIABLE);
		} catch (IOException | RuntimeException e) {
			log.debug("close failed for {}", session.getId(), e);
		}
	}

	@Override
	public final void afterConnectionEstablished(WebSocketSession session) throws IOException {
		if (!subscribe(session)) {
			session.close(CloseStatus.BAD_DATA);
			return;
		}
		sessions.put(session.getId(),
				new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_LIMIT_BYTES));
	}

	@Override
	public final void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		sessions.remove(session.getId());
	}

	@Override
	public final void handleTransportError(WebSocketSession session, Throwable exception) {
		sessions.remove(session.getId());
	}
}
