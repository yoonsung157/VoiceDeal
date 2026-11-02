package com.voicedeal.common;

import java.io.Serial;
import java.io.Serializable;
import java.security.Principal;

/**
 * 세션에 저장되는 로그인 사용자. Spring Session이 직렬화해 DB에 두므로 필드를 바꾸면 기존 세션을 읽지 못한다.
 * getName()은 Spring Session의 사용자별 세션 색인(PRINCIPAL_NAME)으로 쓰인다.
 */
public record AuthenticatedUser(long id, String loginId) implements Principal, Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	@Override
	public String getName() {
		return Long.toString(id);
	}
}
