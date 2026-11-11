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
 * 키별 연속 실패를 세어 잠시 막는다. 서버 한 대 기준의 메모리 기록이라 재시작하면 초기화된다.
 * 키에 따라 한도와 잠금 시간이 다르다(2026-11-11 점검 ⑤): 로그인은 "아이디+접속 주소"(남이 틀려도 주인 주소는 안 잠김),
 * 접속 주소 하나의 로그인 실패 전체, 가입 시도, 비밀번호 변경·탈퇴의 비밀번호 확인. 없는 아이디도 똑같이 세어 존재 여부가 드러나지 않게 한다.
 */
@Component
class LoginAttemptLimiter {

	/** 한도와 잠금 시간. 실패가 maxFailures번이 되면 lock 동안 막는다. */
	record Policy(int maxFailures, Duration lock) {
	}

	static final int MAX_FAILURES = 5;
	static final Duration LOCK_DURATION = Duration.ofMinutes(5);
	static final Policy DEFAULT = new Policy(MAX_FAILURES, LOCK_DURATION);
	static final int PRUNE_THRESHOLD = 10_000;
	/**
	 * 정리한 뒤에도 이보다 많으면(잠긴 키만 수만 개) 기록을 비운다. 잠금이 풀리는 손해보다 메모리가 끝없이 느는 쪽을 막는다.
	 * 키는 짧은 아이디·주소만 쓰므로 이 한도까지 차도 수 MB다(2026-11-11 점검).
	 */
	static final int HARD_LIMIT = 50_000;

	private record Attempts(int failures, Instant lockedUntil, Instant lastFailure, Duration lock) {
	}

	private final Clock clock;
	private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();
	/** 다음에 정리할 크기. 정리할 때마다 늘려(최대 HARD_LIMIT) 실패마다 전체를 훑지 않게 한다. */
	private volatile int nextPrune = PRUNE_THRESHOLD;

	@Autowired
	LoginAttemptLimiter() {
		this(Clock.systemUTC());
	}

	LoginAttemptLimiter(Clock clock) {
		this.clock = clock;
	}

	void checkAllowed(String key) {
		checkAllowed(key, "LOGIN_LOCKED", "로그인 실패가 반복되어 5분 동안 로그인할 수 없습니다.");
	}

	/** 잠겨 있으면 429와 함께 code·message로 거절한다. */
	void checkAllowed(String key, String code, String message) {
		if (isLocked(key)) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, code, message);
		}
	}

	boolean isLocked(String key) {
		Attempts current = attempts.get(key);
		return current != null && current.lockedUntil() != null && clock.instant().isBefore(current.lockedUntil());
	}

	void recordFailure(String key) {
		recordFailure(key, DEFAULT);
	}

	void recordFailure(String key, Policy policy) {
		Instant now = clock.instant();
		attempts.compute(key, (k, current) -> {
			// 잠금이 풀렸거나 잠금 시간 넘게 새 실패가 없었으면 처음부터 다시 센다.
			boolean fresh = current == null || isExpiredLock(current, now) || isStale(current, now);
			int failures = fresh ? 1 : current.failures() + 1;
			return new Attempts(failures, failures >= policy.maxFailures() ? now.plus(policy.lock()) : null, now, policy.lock());
		});
		if (attempts.size() > nextPrune) {
			prune(now);
		}
	}

	/**
	 * 풀린 잠금과 잠금 시간 넘게 새 실패가 없던 기록만 지운다. 예전에는 잠기지 않은 기록을 모두 지워서, 잠긴 아이디가 1만 개를
	 * 넘으면 새 실패가 곧바로 지워져 어떤 아이디도 잠기지 않았다(무제한 비밀번호 대입, 2026-11-11 점검에서 찾음).
	 */
	private synchronized void prune(Instant now) {
		if (attempts.size() <= nextPrune) {
			return;
		}
		attempts.values().removeIf(value -> isExpiredLock(value, now) || isStale(value, now));
		if (attempts.size() > HARD_LIMIT) {
			attempts.clear();
		}
		nextPrune = Math.min(HARD_LIMIT, Math.max(PRUNE_THRESHOLD, attempts.size() * 2));
	}

	void recordSuccess(String key) {
		attempts.remove(key);
	}

	private static boolean isExpiredLock(Attempts attempts, Instant now) {
		return attempts.lockedUntil() != null && !now.isBefore(attempts.lockedUntil());
	}

	private static boolean isStale(Attempts attempts, Instant now) {
		return attempts.lockedUntil() == null && attempts.lastFailure().isBefore(now.minus(attempts.lock()));
	}
}
