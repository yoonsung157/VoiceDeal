package com.voicedeal.user;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.voicedeal.common.ApiException;

class LoginAttemptLimiterTest {

	private Instant now = Instant.parse("2026-11-02T00:00:00Z");
	private final LoginAttemptLimiter limiter = new LoginAttemptLimiter(new Clock() {
		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}
	});

	@Test
	void locksAfterMaxFailuresUntilTheLockExpires() {
		failTimes(LoginAttemptLimiter.MAX_FAILURES - 1);
		assertThatCode(() -> limiter.checkAllowed("alice")).doesNotThrowAnyException();

		limiter.recordFailure("alice");
		assertThatThrownBy(() -> limiter.checkAllowed("alice")).isInstanceOf(ApiException.class).hasMessageContaining("5분");
		assertThatCode(() -> limiter.checkAllowed("bob")).doesNotThrowAnyException();

		now = now.plus(LoginAttemptLimiter.LOCK_DURATION).minusSeconds(1);
		assertThatThrownBy(() -> limiter.checkAllowed("alice")).isInstanceOf(ApiException.class);
		now = now.plusSeconds(1);
		assertThatCode(() -> limiter.checkAllowed("alice")).doesNotThrowAnyException();
	}

	@Test
	void failuresAfterAnExpiredLockStartCountingAgain() {
		failTimes(LoginAttemptLimiter.MAX_FAILURES);
		now = now.plus(LoginAttemptLimiter.LOCK_DURATION);
		limiter.recordFailure("alice");
		assertThatCode(() -> limiter.checkAllowed("alice")).doesNotThrowAnyException();
	}

	@Test
	void successResetsTheCount() {
		failTimes(LoginAttemptLimiter.MAX_FAILURES - 1);
		limiter.recordSuccess("alice");
		failTimes(LoginAttemptLimiter.MAX_FAILURES - 1);
		now = now.plus(Duration.ofSeconds(1));
		assertThatCode(() -> limiter.checkAllowed("alice")).doesNotThrowAnyException();
	}

	private void failTimes(int times) {
		for (int i = 0; i < times; i++) {
			limiter.recordFailure("alice");
		}
	}
}
