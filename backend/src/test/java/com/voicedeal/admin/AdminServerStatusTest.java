package com.voicedeal.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class AdminServerStatusTest {

	@TempDir
	Path dir;

	private static final AdminServerStatus.Limits DEFAULT = new AdminServerStatus.Limits(15, 10, 90, 5);

	private Path meminfo(String content) throws IOException {
		Path file = dir.resolve("meminfo");
		Files.writeString(file, content);
		return file;
	}

	@Test
	void memoryUsesMemAvailableLikeFreeCommand() throws IOException {
		Path file = meminfo("MemTotal:        2000000 kB\nMemFree:          100000 kB\nMemAvailable:     900000 kB\n");
		var status = new AdminServerStatus(dir, file, DEFAULT, new ErrorLogCounter(Clock.systemUTC())).read();
		assertThat(status.memory().totalBytes()).isEqualTo(2_000_000L * 1024);
		assertThat(status.memory().freeBytes()).isEqualTo(900_000L * 1024);
		assertThat(status.memory().warn()).isFalse();
	}

	@Test
	void warnsWhenFreeMemoryIsBelowLimit() throws IOException {
		Path file = meminfo("MemTotal:        2000000 kB\nMemAvailable:     150000 kB\n");
		assertThat(new AdminServerStatus(dir, file, DEFAULT, new ErrorLogCounter(Clock.systemUTC())).read().memory().warn()).isTrue();
	}

	@Test
	void diskWarnsOnlyWhenLimitIsAboveFreeShare() {
		var counter = new ErrorLogCounter(Clock.systemUTC());
		var normal = new AdminServerStatus(dir, dir.resolve("missing"), new AdminServerStatus.Limits(0, 10, 90, 5), counter).read();
		assertThat(normal.disk().totalBytes()).isPositive();
		assertThat(normal.disk().warn()).isFalse();
		// 여유 비율이 100%를 넘을 수는 없으므로 기준을 100으로 두면 언제나 경고다(화면 경고 시험에도 쓰는 방법).
		var forced = new AdminServerStatus(dir, dir.resolve("missing"), new AdminServerStatus.Limits(100, 10, 90, 5), counter).read();
		assertThat(forced.disk().warn()).isTrue();
		assertThat(forced.heap().maxBytes()).isPositive();
	}

	@Test
	void errorsWarnAtLimitAndForgetAfterADay() {
		var clock = new MutableClock(Instant.parse("2026-11-03T00:00:00Z"));
		var counter = new ErrorLogCounter(clock);
		var status = new AdminServerStatus(dir, dir.resolve("missing"), DEFAULT, counter);
		for (int i = 0; i < 4; i++) counter.record();
		assertThat(status.read().errors().last24h()).isEqualTo(4);
		assertThat(status.read().errors().warn()).isFalse();
		counter.record();
		assertThat(status.read().errors().warn()).isTrue();
		assertThat(status.read().errors().countingSince()).isEqualTo("2026-11-03T00:00:00Z");
		clock.now = clock.now.plus(Duration.ofHours(25));
		assertThat(status.read().errors().last24h()).isZero();
	}

	@Test
	void countsErrorLogsFromTheRootLogger() {
		var counter = new ErrorLogCounter();
		try {
			var logger = LoggerFactory.getLogger(AdminServerStatusTest.class);
			logger.warn("경고는 세지 않음");
			logger.error("시험 오류 로그");
			assertThat(counter.last24h()).isEqualTo(1);
		} finally {
			counter.detach();
		}
	}

	private static final class MutableClock extends Clock {
		Instant now;

		MutableClock(Instant now) {
			this.now = now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
