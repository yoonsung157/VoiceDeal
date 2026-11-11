package com.voicedeal.livetable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.HashMap;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.SessionLimitExceededException;

class LiveTableNotifierTest {

	private final LiveTableNotifier notifier = new LiveTableNotifier();

	@Test
	void aStuckConnectionIsClosedAndDoesNotStopTheOthers() throws Exception {
		// 느린 연결이 버퍼·시간 한도를 넘어 SessionLimitExceededException을 던져도 나머지 연결에는 알림이 가고,
		// 막힌 연결은 닫혀 "보는 사람 수"에서 빠진다(2026-11-11 점검 ④).
		WebSocketSession stuck = session("stuck");
		doThrow(new SessionLimitExceededException("buffer full", CloseStatus.SESSION_NOT_RELIABLE))
				.when(stuck).sendMessage(any(WebSocketMessage.class));
		WebSocketSession healthy = session("healthy");
		notifier.afterConnectionEstablished(stuck);
		notifier.afterConnectionEstablished(healthy);
		assertThat(notifier.watchers("BACCARAT")).isEqualTo(2);

		notifier.tableChanged("BACCARAT");
		notifier.tableChanged("BACCARAT");

		verify(healthy, times(2)).sendMessage(any(WebSocketMessage.class));
		verify(stuck).close(CloseStatus.SESSION_NOT_RELIABLE);
		assertThat(notifier.watchers("BACCARAT")).isEqualTo(1);
	}

	@Test
	void aFailingCloseIsIgnored() throws Exception {
		WebSocketSession broken = session("broken");
		doThrow(new IllegalStateException("closed")).when(broken).sendMessage(any(WebSocketMessage.class));
		doThrow(new IllegalStateException("already closed")).when(broken).close(any(CloseStatus.class));
		notifier.afterConnectionEstablished(broken);

		notifier.ping();

		assertThat(notifier.watchers("BACCARAT")).isZero();
	}

	private static WebSocketSession session(String id) {
		WebSocketSession session = mock(WebSocketSession.class);
		when(session.getId()).thenReturn(id);
		when(session.getUri()).thenReturn(URI.create("ws://localhost/api/live-tables/ws?game=BACCARAT"));
		when(session.getAttributes()).thenReturn(new HashMap<>());
		when(session.isOpen()).thenReturn(true);
		return session;
	}
}
