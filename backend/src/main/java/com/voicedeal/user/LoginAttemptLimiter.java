package com.voicedeal.user;

import com.voicedeal.common.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 아이디별 연속 로그인 실패를 세어 잠시 막는다. 서버 한 대 기준의 메모리 기록이라 재시작하면 초기화된다.
 * 존재하지 않는 아이디도 똑같이 세어 아이디 존재 여부가 드러나지 않게 한다.
 */
@Component
class LoginAttemptLimiter {

	static final int MAX_FAILURES = 5;
	static final Duration LOCK_DURATION = Duration.ofMinutes(5);
	private static final int PRUNE_THRESHOLD = 10_000;

	private record Attempts(int failures, Instant lockedUntil) {
	}

	private final Clock clock;
	private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

	@Autowired
	LoginAttemptLimiter() {
		this(Clock.systemUTC());
	}

	LoginAttemptLimiter(Clock clock) {
		this.clock = clock;
	}

	void checkAllowed(String loginId) {
		Attempts current = attempts.get(loginId);
		if (current != null && current.lockedUntil() != null && clock.instant().isBefore(current.lockedUntil())) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_LOCKED", "로그인 실패가 반복되어 5분 동안 로그인할 수 없습니다.");
		}
	}

	void recordFailure(String loginId) {
		Instant now = clock.instant();
		attempts.compute(loginId, (key, current) -> {
			// 잠금이 풀린 뒤의 실패는 처음부터 다시 센다.
			int failures = current == null || isExpiredLock(current, now) ? 1 : current.failures() + 1;
			return new Attempts(failures, failures >= MAX_FAILURES ? now.plus(LOCK_DURATION) : null);
		});
		if (attempts.size() > PRUNE_THRESHOLD) {
			attempts.values().removeIf(value -> value.lockedUntil() == null || isExpiredLock(value, now));
		}
	}

	void recordSuccess(String loginId) {
		attempts.remove(loginId);
	}

	private static boolean isExpiredLock(Attempts attempts, Instant now) {
		return attempts.lockedUntil() != null && !now.isBefore(attempts.lockedUntil());
	}
}
