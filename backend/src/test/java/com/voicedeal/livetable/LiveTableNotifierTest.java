package com.voicedeal.livetable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.HashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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

	@Test
	void frequentChangesAreBatchedButPhaseChangesGoOutAtOnce() throws Exception {
		// 걸기·취소는 테이블마다 한 번으로 모으고, 단계가 바뀌면 바로 보낸다. 바뀐 횟수는 커밋마다 오른다.
		ScheduledExecutorService flusher = mock(ScheduledExecutorService.class);
		LiveTableNotifier batched = new LiveTableNotifier(500, flusher);
		WebSocketSession watcher = session("watcher");
		batched.afterConnectionEstablished(watcher);

		batched.tableChanged("BACCARAT");
		batched.tableChanged("BACCARAT");
		batched.tableChanged("BACCARAT");
		ArgumentCaptor<Runnable> flush = ArgumentCaptor.forClass(Runnable.class);
		verify(flusher, times(1)).schedule(flush.capture(), eq(500L), eq(TimeUnit.MILLISECONDS));
		verify(watcher, never()).sendMessage(any(WebSocketMessage.class));
		assertThat(batched.version("BACCARAT")).isEqualTo(3);

		flush.getValue().run();
		verify(watcher, times(1)).sendMessage(any(WebSocketMessage.class));

		// 기다리는 중에 단계가 바뀌면 바로 보내고, 늦게 도는 모아 보내기는 아무것도 보내지 않는다.
		batched.tableChanged("BACCARAT");
		batched.phaseChanged("BACCARAT");
		verify(watcher, times(2)).sendMessage(any(WebSocketMessage.class));
		verify(flusher, times(2)).schedule(flush.capture(), eq(500L), eq(TimeUnit.MILLISECONDS));
		flush.getValue().run();
		verify(watcher, times(2)).sendMessage(any(WebSocketMessage.class));
		assertThat(batched.version("BACCARAT")).isEqualTo(5);
		assertThat(batched.version("CRASH")).isZero();
	}

	@Test
	void sharedViewsAreReusedOnlyWhileNothingChanged() {
		SharedViews views = new SharedViews(notifier, 60_000);
		AtomicInteger loads = new AtomicInteger();
		assertThat(views.get("CRASH", "round-1", loads::incrementAndGet)).isEqualTo(1);
		assertThat(views.get("CRASH", "round-1", loads::incrementAndGet)).isEqualTo(1);
		// 열쇠(판·단계)가 바뀌거나 커밋된 변화가 있으면 다시 읽는다.
		assertThat(views.get("CRASH", "round-2", loads::incrementAndGet)).isEqualTo(2);
		notifier.tableChanged("CRASH");
		assertThat(views.get("CRASH", "round-2", loads::incrementAndGet)).isEqualTo(3);
		// 다른 테이블의 변화는 상관없다.
		notifier.tableChanged("BACCARAT");
		assertThat(views.get("CRASH", "round-2", loads::incrementAndGet)).isEqualTo(3);
		// 0이면 기억하지 않는다.
		SharedViews off = new SharedViews(notifier, 0);
		off.get("CRASH", "round-2", loads::incrementAndGet);
		assertThat(off.get("CRASH", "round-2", loads::incrementAndGet)).isEqualTo(5);
	}

	@Test
	void phaseClockSkipsTheDatabaseWhileIdleWithoutWatchersOrBeforeThePhaseEnds() {
		PhaseClock clock = new PhaseClock();
		// 서버를 막 켜면 한 번은 DB를 본다.
		assertThat(clock.due("CRASH", 0)).isTrue();
		clock.seen("CRASH", "IDLE", null, false);
		assertThat(clock.due("CRASH", 0)).isFalse();
		assertThat(clock.due("CRASH", 1)).isTrue();
		clock.seen("CRASH", "BETTING", 10.0, false);
		assertThat(clock.due("CRASH", 1)).isFalse();
		clock.seen("CRASH", "BETTING", -0.1, false);
		assertThat(clock.due("CRASH", 1)).isTrue();
		// 단계를 넘겼거나 끝 시각이 없으면 다음 틱에 다시 본다.
		clock.seen("CRASH", "IDLE", null, true);
		assertThat(clock.due("CRASH", 0)).isTrue();
		clock.seen("BACCARAT", "CLOSING", null, false);
		assertThat(clock.due("BACCARAT", 0)).isTrue();
		clock.seen("BACCARAT", "SHOWING", 30.0, false);
		clock.forget("BACCARAT");
		assertThat(clock.due("BACCARAT", 0)).isTrue();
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
