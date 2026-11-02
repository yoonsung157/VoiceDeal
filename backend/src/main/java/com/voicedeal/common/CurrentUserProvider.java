package com.voicedeal.common;

import jakarta.servlet.http.HttpServletRequest;

/** 요청의 사용자 식별. 구현은 로그인 세션(SessionUserProvider)이며, dev 프로필에서는 개발용 헤더도 로그인으로 인정한다. */
public interface CurrentUserProvider {

	long requireUserId(HttpServletRequest request);
}
