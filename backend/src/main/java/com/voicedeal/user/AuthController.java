package com.voicedeal.user;

import org.springframework.context.annotation.Profile;
import com.voicedeal.common.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Profile("!skeleton")
@RestController
@RequestMapping("/api/auth")
class AuthController {

	record SignupRequest(String loginId, String password, String nickname) {
	}

	record LoginRequest(String loginId, String password) {
	}

	private final AccountService accounts;
	private final LoginSessions loginSessions;

	AuthController(AccountService accounts, LoginSessions loginSessions) {
		this.accounts = accounts;
		this.loginSessions = loginSessions;
	}

	/** 가입하면 바로 로그인된 상태가 된다. */
	@PostMapping("/signup")
	@ResponseStatus(HttpStatus.CREATED)
	MeResponse signUp(@RequestBody SignupRequest body, HttpServletRequest request, HttpServletResponse response) {
		AuthenticatedUser user = accounts.signUp(body.loginId(), body.password(), body.nickname(), request.getRemoteAddr());
		loginSessions.start(user, request, response);
		return MeResponse.of(accounts.activeAccount(user.id()));
	}

	@PostMapping("/login")
	MeResponse login(@RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
		AuthenticatedUser user = accounts.authenticate(body.loginId(), body.password(), request.getRemoteAddr());
		loginSessions.start(user, request, response);
		return MeResponse.of(accounts.activeAccount(user.id()));
	}

	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void logout(HttpServletRequest request, HttpServletResponse response) {
		loginSessions.end(request, response);
	}
}
