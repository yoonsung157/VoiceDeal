package com.voicedeal.livetable;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
 *
 * 걸기·취소·멈추기처럼 자주 생기는 변화({@link #tableChanged})는 테이블마다 {@code voicedeal.live-tables.notify-delay-ms}
 * (기본 0.5초)에 한 번으로 모아 보낸다. 받은 화면마다 다시 조회하므로, 30명이 연달아 걸 때 조회가 사람 수의 제곱으로 늘지 않게 한다.
 * 단계가 바뀌는 알림({@link #phaseChanged}: 베팅 시작·마감·결과·출발·터짐·도착)은 늦추지 않는다. 0이면 모으지 않는다(단위 테스트).
 * 커밋될 때마다 테이블의 "바뀐 횟수"를 올려, 조회가 기억해 둔 공통 부분({@link SharedViews})을 바로 버리게 한다.
 */
@Component
public class LiveTableNotifier extends TextWebSocketHandler implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(LiveTableNotifier.class);
	private static final String GAME_ATTRIBUTE = "liveTableGame";
	private static final Set<String> GAMES = Set.of("BACCARAT", "DRAGON_TIGER", "CRASH", "RACCOON_RACE");
	private static final int SEND_TIME_LIMIT_MS = 5000;
	private static final int BUFFER_LIMIT_BYTES = 64 * 1024;

	private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
	private final Map<String, AtomicLong> versions = new ConcurrentHashMap<>();
	/** 모아 보내기를 기다리는 테이블. */
	private final Set<String> waiting = ConcurrentHashMap.newKeySet();
	private final long delayMs;
	private final ScheduledExecutorService flusher;

	/** 모으지 않고 바로 보낸다(단위 테스트). */
	public LiveTableNotifier() {
		this(0, null);
	}

	@Autowired
	public LiveTableNotifier(@Value("${voicedeal.live-tables.notify-delay-ms:500}") long delayMs) {
		this(delayMs, delayMs > 0 ? Executors.newSingleThreadScheduledExecutor(r -> {
			Thread thread = new Thread(r, "live-table-notify");
			thread.setDaemon(true);
			return thread;
		}) : null);
	}

	LiveTableNotifier(long delayMs, ScheduledExecutorService flusher) {
		this.delayMs = delayMs;
		this.flusher = flusher;
	}

	/** 걸기·취소·멈추기처럼 자주 생기는 변화. 쓰기 트랜잭션 안이면 커밋된 뒤에만, 테이블마다 모아서 보낸다. */
	public void tableChanged(String gameType) {
		changed(gameType, false);
	}

	/** 단계가 바뀜(베팅 시작·마감·결과·출발·터짐·도착·쉬기). 커밋된 뒤 바로 보낸다. */
	public void phaseChanged(String gameType) {
		changed(gameType, true);
	}

	/** 커밋된 변화 횟수. 조회가 기억한 값이 아직 맞는지 비교한다. */
	public long version(String gameType) {
		AtomicLong version = versions.get(gameType);
		return version == null ? 0 : version.get();
	}

	private void changed(String gameType, boolean now) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			committed(Map.of(gameType, now));
			return;
		}
		pending().merge(gameType, now, Boolean::logicalOr);
	}

	private void committed(Map<String, Boolean> games) {
		games.forEach((game, now) -> {
			versions.computeIfAbsent(game, g -> new AtomicLong()).incrementAndGet();
			if (now || flusher == null) {
				waiting.remove(game);
				send(game);
			}
			else if (waiting.add(game)) {
				flusher.schedule(() -> flush(game), delayMs, TimeUnit.MILLISECONDS);
			}
		});
	}

	private void flush(String game) {
		try {
			if (waiting.remove(game)) {
				send(game);
			}
		} catch (RuntimeException e) {
			log.warn("live table delayed notify failed for {}", game, e);
		}
	}

	@SuppressWarnings("unchecked")
	private Map<String, Boolean> pending() {
		Object existing = TransactionSynchronizationManager.getResource(this);
		if (existing != null) {
			return (Map<String, Boolean>) existing;
		}
		Map<String, Boolean> pending = new LinkedHashMap<>();
		TransactionSynchronizationManager.bindResource(this, pending);
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				TransactionSynchronizationManager.unbindResourceIfPossible(LiveTableNotifier.this);
				if (status == STATUS_COMMITTED) {
					committed(pending);
				}
			}
		});
		return pending;
	}

	private void send(String game) {
		String payload = "{\"type\":\"table-changed\",\"game\":\"" + game + "\"}";
		for (WebSocketSession session : sessions.values()) {
			if (game.equals(session.getAttributes().get(GAME_ATTRIBUTE))) {
				deliver(session, payload);
			}
		}
	}

	@Override
	public void destroy() {
		if (flusher != null) {
			flusher.shutdownNow();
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
