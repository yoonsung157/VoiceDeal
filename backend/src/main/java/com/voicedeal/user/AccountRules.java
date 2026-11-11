package com.voicedeal.user;

import com.voicedeal.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/** 아이디·비밀번호·닉네임 입력 규칙. 프론트 features/auth/validation.ts와 같은 규칙을 유지한다. */
final class AccountRules {

	private static final Pattern LOGIN_ID = Pattern.compile("[a-z0-9_]{4,20}");
	static final int PASSWORD_MIN_LENGTH = 8;
	// BCrypt는 72바이트까지만 반영하고 Spring Security는 초과 입력을 거부한다.
	static final int PASSWORD_MAX_BYTES = 72;
	static final int NICKNAME_MAX_LENGTH = 30;

	private AccountRules() {
	}

	/** 가입 규칙에 맞는 아이디인지(이미 정리된 값). 로그인에서 형식이 틀린 값을 메모리 기록 전에 걸러 낸다. */
	static boolean isLoginId(String normalized) {
		return normalized != null && normalized.length() <= 20 && LOGIN_ID.matcher(normalized).matches();
	}

	/** 앞뒤 공백을 지우고 소문자로 맞춘다. 대소문자만 다른 아이디는 같은 아이디다. */
	static String loginId(String raw) {
		String loginId = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
		if (!LOGIN_ID.matcher(loginId).matches()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LOGIN_ID", "아이디는 영문 소문자, 숫자, _로 4~20자여야 합니다.");
		}
		return loginId;
	}

	static String password(String raw) {
		if (raw == null || raw.codePointCount(0, raw.length()) < PASSWORD_MIN_LENGTH
				|| raw.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_BYTES) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD", "비밀번호는 8자 이상, 영문 기준 72자 이하여야 합니다.");
		}
		return raw;
	}

	static String nickname(String raw) {
		String nickname = raw == null ? "" : raw.strip();
		int length = nickname.codePointCount(0, nickname.length());
		if (length < 1 || length > NICKNAME_MAX_LENGTH || nickname.codePoints().anyMatch(Character::isISOControl)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_NICKNAME", "닉네임은 1~30자여야 합니다.");
		}
		return nickname;
	}
}
