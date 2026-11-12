package com.voicedeal.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class ApiExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	public record ErrorResponse(String code, String message) {
	}

	@ExceptionHandler(ApiException.class)
	public ResponseEntity<ErrorResponse> handle(ApiException e) {
		return ResponseEntity.status(e.status()).body(new ErrorResponse(e.code(), e.getMessage()));
	}

	@ExceptionHandler({ HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class })
	public ResponseEntity<ErrorResponse> handleUnreadable(Exception e) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST)
				.body(new ErrorResponse("INVALID_REQUEST", "요청 형식이 올바르지 않습니다."));
	}

	/**
	 * DB 제약(잔액이 음수가 되면 안 됨 등)이 막은 요청. 트랜잭션은 이미 되돌려졌다. 예전에는 Spring 기본 오류 형식의 500이라
	 * 화면이 다른 오류와 구별하지 못했다(2026-11-11 점검 ⑬). 내부 내용은 응답에 넣지 않고 로그에만 남긴다.
	 */
	@ExceptionHandler(DataIntegrityViolationException.class)
	public ResponseEntity<ErrorResponse> handleConstraint(DataIntegrityViolationException e) {
		log.warn("request rejected by a database constraint", e);
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ErrorResponse("CONFLICT", "처리할 수 없는 요청이에요. 화면을 새로 불러온 뒤 다시 시도해 주세요."));
	}

	/** 게임 엔진의 상태 오류·계산 넘침 같은 예상 밖 오류. 같은 형식으로 답하고 로그에 남긴다. */
	@ExceptionHandler({ IllegalStateException.class, ArithmeticException.class })
	public ResponseEntity<ErrorResponse> handleUnexpected(RuntimeException e) {
		log.error("unexpected error while handling a request", e);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
				.body(new ErrorResponse("INTERNAL_ERROR", "서버에서 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요."));
	}
}
