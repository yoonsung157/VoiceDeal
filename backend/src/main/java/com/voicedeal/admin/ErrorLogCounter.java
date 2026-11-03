package com.voicedeal.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import jakarta.annotation.PreDestroy;

/**
 * 최근 24시간 ERROR 로그 수. 서버 로그(journald)는 앱 계정이 읽을 수 없으므로, 앱 안에서 루트 로거에 붙어 직접 센다.
 * 앱을 다시 시작하면 0부터 다시 세며, 그 시각을 countingSince로 알려 준다.
 */
@Component
@Profile("!skeleton")
public class ErrorLogCounter {

	static final Duration WINDOW = Duration.ofHours(24);
	/** 오류가 폭주해도 메모리를 지키도록 시각은 이만큼만 기억한다(넘으면 오래된 것부터 버려 "이상"으로 센다). */
	static final int MAX_KEPT = 10_000;

	private final Clock clock;
	private final Instant since;
	private final Deque<Instant> times = new ArrayDeque<>();
	private final Appender appender = new Appender();

	@Autowired
	public ErrorLogCounter() {
		this(Clock.systemUTC());
		if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
			appender.setContext(context);
			appender.setName("voicedeal-error-counter");
			appender.start();
			context.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(appender);
		}
	}

	ErrorLogCounter(Clock clock) {
		this.clock = clock;
		this.since = clock.instant();
	}

	public Instant countingSince() {
		return since;
	}

	public synchronized int last24h() {
		prune(clock.instant());
		return times.size();
	}

	synchronized void record() {
		Instant now = clock.instant();
		times.addLast(now);
		if (times.size() > MAX_KEPT) times.removeFirst();
		prune(now);
	}

	private void prune(Instant now) {
		Instant cutoff = now.minus(WINDOW);
		while (!times.isEmpty() && times.peekFirst().isBefore(cutoff)) times.removeFirst();
	}

	@PreDestroy
	void detach() {
		if (appender.getContext() instanceof LoggerContext context) context.getLogger(Logger.ROOT_LOGGER_NAME).detachAppender(appender);
		appender.stop();
	}

	private final class Appender extends AppenderBase<ILoggingEvent> {
		@Override
		protected void append(ILoggingEvent event) {
			if (event.getLevel().isGreaterOrEqual(Level.ERROR)) record();
		}
	}
}
