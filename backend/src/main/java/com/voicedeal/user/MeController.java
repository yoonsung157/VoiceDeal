package com.voicedeal.user;

import org.springframework.context.annotation.Profile;
import com.voicedeal.common.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Profile("!skeleton")
@RestController
@RequestMapping("/api/me")
class MeController {

	record NicknameRequest(String nickname) {
	}

	record PasswordChangeRequest(String currentPassword, String newPassword) {
	}

	record WithdrawRequest(String password) {
	}

	private final AccountService accounts;
	private final LoginSessions loginSessions;

	MeController(AccountService accounts, LoginSessions loginSessions) {
		this.accounts = accounts;
		this.loginSessions = loginSessions;
	}

	@GetMapping
	MeResponse me(@AuthenticationPrincipal AuthenticatedUser me) {
		return MeResponse.of(accounts.activeAccount(me.id()));
	}

	@PatchMapping("/nickname")
	MeResponse changeNickname(@AuthenticationPrincipal AuthenticatedUser me, @RequestBody NicknameRequest body) {
		return MeResponse.of(accounts.changeNickname(me.id(), body.nickname()));
	}

	/**
	 * 바꾼 뒤 다른 기기의 세션은 끝내고 지금 세션만 유지한다. 지금 세션도 ID를 새로 바꾼다: 세션 ID가 새어 비밀번호를 바꾸는
	 * 경우라면 예전 ID를 가진 사람이 계속 쓸 수 있었다(2026-11-11 점검 ⑤).
	 */
	@PostMapping("/password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changePassword(@AuthenticationPrincipal AuthenticatedUser me, @RequestBody PasswordChangeRequest body,
			HttpServletRequest request, HttpServletResponse response) {
		accounts.changePassword(me.id(), body.currentPassword(), body.newPassword());
		loginSessions.endOthers(me.id(), request);
		loginSessions.renew(request, response);
	}

	@DeleteMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void withdraw(@AuthenticationPrincipal AuthenticatedUser me, @RequestBody WithdrawRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		accounts.withdraw(me.id(), body.password());
		loginSessions.endAll(me.id(), request, response);
	}
}
