package com.voicedeal.common;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/** 로그인 구현 전 dev 외 프로필의 기본값. 사용자 기능은 모두 401로 거부한다. */
@Component
@Profile("!dev")
public class NoAuthUserProvider implements CurrentUserProvider {

	@Override
	public long requireUserId(HttpServletRequest request) {
		throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_NOT_CONFIGURED", "로그인이 아직 구현되지 않았습니다.");
	}
}
