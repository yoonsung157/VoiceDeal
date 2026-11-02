package com.voicedeal.user;

/** 로그인 사용자에게 보여주는 공개 정보. 비밀번호 해시·상태 같은 내부 값은 넣지 않는다. */
public record MeResponse(long id, String loginId, String nickname, long balance, String role) {

	static MeResponse of(UserAccount account) {
		return new MeResponse(account.id(), account.loginId(), account.nickname(), account.chipBalance(), account.role());
	}
}
