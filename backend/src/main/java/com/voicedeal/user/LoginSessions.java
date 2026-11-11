package com.voicedeal.user;

import org.springframework.context.annotation.Profile;
import com.voicedeal.common.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.stereotype.Component;

/** 로그인 세션의 시작·종료. 세션은 Spring Session이 DB에 저장하며 사용자 id로 색인된다. */
@Profile("!skeleton")
@Component
class LoginSessions {

	private final SecurityContextRepository contextRepository;
	private final CookieCsrfTokenRepository csrfTokenRepository;
	private final FindByIndexNameSessionRepository<?> sessions;

	LoginSessions(SecurityContextRepository contextRepository, CookieCsrfTokenRepository csrfTokenRepository,
			FindByIndexNameSessionRepository<?> sessions) {
		this.contextRepository = contextRepository;
		this.csrfTokenRepository = csrfTokenRepository;
		this.sessions = sessions;
	}

	void start(AuthenticatedUser user, HttpServletRequest request, HttpServletResponse response) {
		// 로그인 전 세션 ID를 이어 쓰지 않는다(세션 고정 공격 방지).
		if (request.getSession(false) != null) {
			request.changeSessionId();
		}
		Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(authentication);
		SecurityContextHolder.setContext(context);
		contextRepository.saveContext(context, request, response);
		rotateCsrfToken(request, response);
	}

	void end(HttpServletRequest request, HttpServletResponse response) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		SecurityContextHolder.clearContext();
		rotateCsrfToken(request, response);
	}

	/**
	 * 로그인 상태가 바뀌면 CSRF 토큰을 바꾸고 새 토큰을 같은 응답에 싣는다. Spring의 기본 전략은 새 토큰을
	 * 늦게 만들어 SPA가 바로 다음 POST에서 403을 받으므로 직접 발급한다.
	 */
	private void rotateCsrfToken(HttpServletRequest request, HttpServletResponse response) {
		csrfTokenRepository.saveToken(null, request, response);
		csrfTokenRepository.saveToken(csrfTokenRepository.generateToken(request), request, response);
	}

	/** 로그인 상태는 그대로 두고 세션 ID와 CSRF 토큰만 새로 바꾼다(비밀번호 변경 뒤). */
	void renew(HttpServletRequest request, HttpServletResponse response) {
		if (request.getSession(false) != null) {
			request.changeSessionId();
		}
		rotateCsrfToken(request, response);
	}

	/** 비밀번호 변경 시 지금 쓰는 세션만 남기고 같은 사용자의 다른 기기 세션을 끝낸다. */
	void endOthers(long userId, HttpServletRequest request) {
		HttpSession current = request.getSession(false);
		String currentId = current == null ? null : current.getId();
		sessions.findByPrincipalName(Long.toString(userId)).keySet().stream()
			.filter(id -> !id.equals(currentId))
			.forEach(sessions::deleteById);
	}

	void endAll(long userId, HttpServletRequest request, HttpServletResponse response) {
		sessions.findByPrincipalName(Long.toString(userId)).keySet().forEach(sessions::deleteById);
		end(request, response);
	}
}
