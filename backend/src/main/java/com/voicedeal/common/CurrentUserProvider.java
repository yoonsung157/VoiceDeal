package com.voicedeal.common;

import jakarta.servlet.http.HttpServletRequest;

/** 요청의 사용자 식별. 로그인 방식이 확정되면 구현을 교체한다. */
public interface CurrentUserProvider {

	long requireUserId(HttpServletRequest request);
}
