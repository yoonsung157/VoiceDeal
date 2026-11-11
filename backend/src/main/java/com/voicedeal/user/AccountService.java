package com.voicedeal.user;

import java.util.Locale;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.common.ApiException;
import com.voicedeal.common.AuthenticatedUser;

/** 가입·로그인과 내 계정 변경. 칩 지급이 함께 일어나는 사용자 생성은 UserService가 맡는다. */
@Service
@Profile("!skeleton")
public class AccountService {

	private final UserRepository users;
	private final UserService userService;
	private final PasswordEncoder passwordEncoder;
	private final LoginAttemptLimiter limiter;
	// 없는 아이디도 해시 비교 시간을 들여 응답 시간으로 아이디 존재 여부가 드러나지 않게 한다.
	private final String timingEqualizerHash;

	AccountService(UserRepository users, UserService userService, PasswordEncoder passwordEncoder, LoginAttemptLimiter limiter) {
		this.users = users;
		this.userService = userService;
		this.passwordEncoder = passwordEncoder;
		this.limiter = limiter;
		this.timingEqualizerHash = passwordEncoder.encode(UUID.randomUUID().toString());
	}

	/**
	 * 사용자 생성과 초기 지급(요청 기록·거래 기록)을 한 트랜잭션으로 처리한다.
	 * 같은 주소(IPv6는 /64)에서는 24시간에 한 계정만 만든다. 탈퇴한 계정도 센다(만들고 지우고 다시 만들기 방지).
	 */
	@Transactional
	public AuthenticatedUser signUp(String rawLoginId, String rawPassword, String rawNickname, String remoteAddr) {
		String loginId = AccountRules.loginId(rawLoginId);
		String password = AccountRules.password(rawPassword);
		String nickname = AccountRules.nickname(rawNickname);
		if (users.findByLoginId(loginId).isPresent()) {
			throw loginIdTaken();
		}
		String signupIp = SignupAddress.key(remoteAddr);
		// 같은 주소의 동시 가입은 주소별 트랜잭션 잠금으로 한 줄로 세워 둘 다 통과하지 않게 한다.
		if (signupIp != null && users.lockSignupIpAndCountRecent(signupIp) > 0) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "SIGNUP_IP_LIMIT", "같은 곳에서는 하루에 계정 하나만 만들 수 있어요. 내일 다시 해 주세요.");
		}
		try {
			long userId = userService.register(loginId, nickname, passwordEncoder.encode(password)).userId();
			if (signupIp != null) {
				users.recordSignupIp(userId, signupIp);
			}
			return new AuthenticatedUser(userId, loginId);
		} catch (DuplicateKeyException e) {
			// 동시에 같은 아이디로 가입하면 고유 제약이 막는다.
			throw loginIdTaken();
		}
	}

	public AuthenticatedUser authenticate(String rawLoginId, String rawPassword) {
		// 형식이 틀린 아이디도 거절 사유를 드러내지 않고 같은 실패로 처리한다.
		// 형식이 틀리면 그런 계정은 있을 수 없으니 실패 기록(메모리)에 남기지 않고 바로 거절한다. 남기면 몇 MB짜리 아이디로
		// 로그인을 반복해 서버 메모리를 채울 수 있었다(2026-11-11 점검). 아이디 형식은 공개 규칙이라 바로 거절해도 드러나는 것이 없다.
		String loginId = rawLoginId == null || rawLoginId.length() > 64 ? "" : rawLoginId.strip().toLowerCase(Locale.ROOT);
		if (!AccountRules.isLoginId(loginId)) {
			throw loginFailed();
		}
		limiter.checkAllowed(loginId);
		UserAccount account = users.findByLoginId(loginId).orElse(null);
		String password = rawPassword == null ? "" : rawPassword;
		boolean matches = passwordMatches(password, account == null ? timingEqualizerHash : account.passwordHash());
		// 비밀번호가 맞을 때만 정지 사실을 알린다(틀리면 다른 실패와 구별되지 않게 한다).
		if (account != null && matches && "SUSPENDED".equals(account.status())) {
			limiter.recordSuccess(loginId);
			throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_SUSPENDED", "관리자가 정지한 계정이에요. 문의는 운영자에게 해 주세요.");
		}
		if (account == null || !matches || !account.isActive()) {
			limiter.recordFailure(loginId);
			throw loginFailed();
		}
		limiter.recordSuccess(loginId);
		return new AuthenticatedUser(account.id(), account.loginId());
	}

	public UserAccount activeAccount(long userId) {
		return users.findAccount(userId).filter(UserAccount::isActive).orElseThrow(AccountService::notLoggedIn);
	}

	@Transactional
	public UserAccount changeNickname(long userId, String rawNickname) {
		String nickname = AccountRules.nickname(rawNickname);
		lockActive(userId);
		users.updateNickname(userId, nickname);
		return activeAccount(userId);
	}

	@Transactional
	public void changePassword(long userId, String currentPassword, String rawNewPassword) {
		UserAccount account = lockActive(userId);
		requireCurrentPassword(account, currentPassword);
		users.updatePasswordHash(userId, passwordEncoder.encode(AccountRules.password(rawNewPassword)));
	}

	/** 거래 기록이 계정을 참조하므로 삭제하지 않고 비활성화한다. 아이디는 다시 쓸 수 없다. */
	@Transactional
	public void withdraw(long userId, String password) {
		UserAccount account = lockActive(userId);
		requireCurrentPassword(account, password);
		users.withdraw(userId);
	}

	private UserAccount lockActive(long userId) {
		return users.lockAccount(userId).filter(UserAccount::isActive).orElseThrow(AccountService::notLoggedIn);
	}

	private void requireCurrentPassword(UserAccount account, String password) {
		if (!passwordMatches(password == null ? "" : password, account.passwordHash())) {
			throw ApiException.badRequest("WRONG_PASSWORD", "현재 비밀번호가 올바르지 않습니다.");
		}
	}

	private boolean passwordMatches(String password, String hash) {
		// 72바이트를 넘는 입력이나 개발용 사용자의 로그인 불가 표식은 예외가 나므로 일치하지 않는 것으로 본다.
		try {
			return passwordEncoder.matches(password, hash);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static ApiException loginFailed() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "LOGIN_FAILED", "아이디 또는 비밀번호가 올바르지 않습니다.");
	}

	private static ApiException loginIdTaken() {
		return ApiException.conflict("LOGIN_ID_TAKEN", "이미 사용 중인 아이디입니다.");
	}

	private static ApiException notLoggedIn() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다.");
	}
}
