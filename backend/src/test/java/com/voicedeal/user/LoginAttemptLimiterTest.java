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

	@Test
	void eachKeyUsesItsOwnPolicyAndOldFailuresStopCounting() {
		LoginAttemptLimiter.Policy strict = new LoginAttemptLimiter.Policy(2, Duration.ofMinutes(1));
		limiter.recordFailure("address", strict);
		limiter.recordFailure("address", strict);
		assertThatThrownBy(() -> limiter.checkAllowed("address", "X", "막힘")).isInstanceOf(ApiException.class).hasMessage("막힘");
		now = now.plus(Duration.ofMinutes(1));
		assertThatCode(() -> limiter.checkAllowed("address")).doesNotThrowAnyException();

		// 잠금 시간 넘게 새 실패가 없으면 처음부터 다시 센다(띄엄띄엄 틀린 실패가 영원히 쌓이지 않음).
		limiter.recordFailure("slow", strict);
		now = now.plus(Duration.ofMinutes(2));
		limiter.recordFailure("slow", strict);
		assertThatCode(() -> limiter.checkAllowed("slow")).doesNotThrowAnyException();
	}

	@Test
	void recordsAreClearedWhenLockedIdsPassTheHardLimit() {
		// 잠긴 아이디만 한도를 넘게 쌓이면(정리해도 줄지 않으면) 기록을 비워 메모리가 끝없이 늘지 않게 한다.
		for (int i = 0; i <= LoginAttemptLimiter.HARD_LIMIT; i++) {
			for (int f = 0; f < LoginAttemptLimiter.MAX_FAILURES; f++) {
				limiter.recordFailure("user" + i);
			}
		}
		assertThatCode(() -> limiter.checkAllowed("user0")).doesNotThrowAnyException();
	}

	@Test
	void aNewIdStillLocksWhenManyOtherIdsAreAlreadyLocked() {
		// 예전 정리 방식은 잠긴 아이디가 1만 개를 넘으면 새 실패를 곧바로 지워 아무도 잠기지 않았다.
		for (int i = 0; i <= LoginAttemptLimiter.PRUNE_THRESHOLD; i++) {
			for (int f = 0; f < LoginAttemptLimiter.MAX_FAILURES; f++) {
				limiter.recordFailure("user" + i);
			}
		}
		failTimes(LoginAttemptLimiter.MAX_FAILURES);
		assertThatThrownBy(() -> limiter.checkAllowed("alice")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> limiter.checkAllowed("user1")).isInstanceOf(ApiException.class);
	}

	@Test
	void staleUnlockedFailuresArePrunedButRecentOnesStay() {
		limiter.recordFailure("old");
		now = now.plus(LoginAttemptLimiter.LOCK_DURATION).plusSeconds(1);
		for (int i = 0; i <= LoginAttemptLimiter.PRUNE_THRESHOLD; i++) {
			limiter.recordFailure("user" + i);
		}
		// "old"의 실패 1회는 지워졌으니 4번 더 틀려도 잠기지 않고, 최근 실패가 있는 user0은 4번 더 틀리면 잠긴다.
		for (int f = 0; f < LoginAttemptLimiter.MAX_FAILURES - 1; f++) {
			limiter.recordFailure("old");
			limiter.recordFailure("user0");
		}
		assertThatCode(() -> limiter.checkAllowed("old")).doesNotThrowAnyException();
		assertThatThrownBy(() -> limiter.checkAllowed("user0")).isInstanceOf(ApiException.class);
	}

	private void failTimes(int times) {
		for (int i = 0; i < times; i++) {
			limiter.recordFailure("alice");
		}
	}
}
