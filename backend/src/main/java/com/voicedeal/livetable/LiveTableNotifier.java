package com.voicedeal.livetable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.util.UriComponentsBuilder;

import com.voicedeal.common.ChangeSocket;

/**
 * 공유 테이블 WebSocket 알림. 연결 주소 {@code /api/live-tables/ws?game=BACCARAT}로 그 테이블을 구독한다.
 * 알림은 "바뀜"만 알리고 받은 쪽은 HTTP로 최신 상태를 다시 읽는다. 연결 관리·보내기·ping은 {@link ChangeSocket}이 한다.
 * 테이블마다 열린 연결 수가 "보는 사람 수"이며, 0명이면 판이 끝난 뒤 쉬게 한다.
 *
 * 걸기·취소·멈추기처럼 자주 생기는 변화({@link #tableChanged})는 테이블마다 {@code voicedeal.live-tables.notify-delay-ms}
 * (기본 0.5초)에 한 번으로 모아 보낸다. 받은 화면마다 다시 조회하므로, 30명이 연달아 걸 때 조회가 사람 수의 제곱으로 늘지 않게 한다.
 * 단계가 바뀌는 알림({@link #phaseChanged}: 베팅 시작·마감·결과·출발·터짐·도착)은 늦추지 않는다. 0이면 모으지 않는다(단위 테스트).
 * 커밋될 때마다 테이블의 "바뀐 횟수"를 올려, 조회가 기억해 둔 공통 부분({@link SharedViews})을 바로 버리게 한다.
 */
@Component
public class LiveTableNotifier extends ChangeSocket<Map<String, Boolean>> implements DisposableBean {

	private static final String GAME_ATTRIBUTE = "liveTableGame";
	private static final Set<String> GAMES = Set.of("BACCARAT", "DRAGON_TIGER", "CRASH", "RACCOON_RACE");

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

	/** 모아 두는 값은 테이블 → 바로 보낼지다. */
	private void changed(String gameType, boolean now) {
		Map<String, Boolean> pending = pending(LinkedHashMap::new);
		if (pending == null) {
			committed(Map.of(gameType, now));
		}
		else {
			pending.merge(gameType, now, Boolean::logicalOr);
		}
	}

	@Override
	protected void committed(Map<String, Boolean> games) {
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

	private void send(String game) {
		String payload = "{\"type\":\"table-changed\",\"game\":\"" + game + "\"}";
		for (WebSocketSession session : connections()) {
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

	/** 그 테이블을 보고 있는 연결 수. */
	public int watchers(String gameType) {
		int count = 0;
		for (WebSocketSession session : connections()) {
			if (gameType.equals(session.getAttributes().get(GAME_ATTRIBUTE)) && session.isOpen()) {
				count++;
			}
		}
		return count;
	}

	@Override
	protected boolean subscribe(WebSocketSession session) {
		String game = session.getUri() == null ? null
				: UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams().getFirst("game");
		if (game == null || !GAMES.contains(game)) {
			return false;
		}
		session.getAttributes().put(GAME_ATTRIBUTE, game);
		return true;
	}
}
