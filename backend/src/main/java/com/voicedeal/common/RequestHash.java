package com.voicedeal.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 정규화한 명령 본문(작업 종류와 key=value 필드를 고정 순서로 나열)의 SHA-256 16진수 해시. */
public final class RequestHash {

	private RequestHash() {
	}

	public static String of(String actionType, String... fields) {
		StringBuilder canonical = new StringBuilder("action=").append(actionType);
		for (String field : fields) {
			canonical.append('\n').append(field);
		}
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
