package com.voicedeal.common;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/** 임시 개발용: X-Dev-User-Id 헤더를 그대로 믿는다. 인증이 아니므로 dev 프로필에서만 켠다. */
@Component
@Profile("dev")
public class DevHeaderUserProvider implements CurrentUserProvider {

	public static final String HEADER = "X-Dev-User-Id";

	@Override
	public long requireUserId(HttpServletRequest request) {
		String value = request.getHeader(HEADER);
		try {
			long userId = Long.parseLong(value);
			if (userId > 0) {
				return userId;
			}
		} catch (NumberFormatException e) {
			// 아래에서 401로 처리한다.
		}
		throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", HEADER + " 헤더가 필요합니다.");
	}
}
