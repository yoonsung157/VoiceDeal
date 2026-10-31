package com.voicedeal.common;

import org.springframework.http.HttpStatus;

/** 클라이언트에 code·message로 전달하는 예외. 트랜잭션 안에서 던지면 모든 변경이 롤백된다. */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;

	public ApiException(HttpStatus status, String code, String message) {
		super(message);
		this.status = status;
		this.code = code;
	}

	public static ApiException badRequest(String code, String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, code, message);
	}

	public static ApiException conflict(String code, String message) {
		return new ApiException(HttpStatus.CONFLICT, code, message);
	}

	public static ApiException notFound(String code, String message) {
		return new ApiException(HttpStatus.NOT_FOUND, code, message);
	}

	public HttpStatus status() {
		return status;
	}

	public String code() {
		return code;
	}
}
