package com.voicedeal.common;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * dev 프로필 전용: X-Dev-User-Id 헤더를 그대로 믿고 그 사용자로 로그인된 것처럼 처리한다. 인증이 아니므로
 * SecurityConfig가 dev 프로필에서만 체인에 넣는다. 세션에는 저장하지 않아 요청마다 헤더가 필요하다.
 */
public class DevHeaderAuthenticationFilter extends OncePerRequestFilter {

	public static final String HEADER = "X-Dev-User-Id";

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Long userId = parse(request.getHeader(HEADER));
		if (userId != null) {
			SecurityContext context = SecurityContextHolder.createEmptyContext();
			context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
					new AuthenticatedUser(userId, "dev_" + userId), null, List.of()));
			SecurityContextHolder.setContext(context);
		}
		chain.doFilter(request, response);
	}

	private static Long parse(String value) {
		try {
			long userId = Long.parseLong(value);
			return userId > 0 ? userId : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
