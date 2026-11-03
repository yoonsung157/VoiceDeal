package com.voicedeal.common;

import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

/**
 * 같은 사용자·요청 ID의 재전송 처리. 호출 전에 사용자 행을 잠가야 동시 재전송이 직렬화된다.
 * 같은 본문이면 저장된 응답을 그대로 돌려주고, 다른 본문이면 충돌로 거부한다.
 */
@Component
@Profile("!skeleton")
public class IdempotentRequests {

	private final ActionRequestRepository requests;
	private final ObjectMapper mapper;

	public IdempotentRequests(ActionRequestRepository requests, ObjectMapper mapper) {
		this.requests = requests;
		this.mapper = mapper;
	}

	public <T> Optional<T> replay(long userId, UUID requestId, String actionType, String requestHash, Class<T> type) {
		return requests.find(userId, requestId).map(stored -> {
			if (!stored.actionType().equals(actionType) || !stored.requestHash().equals(requestHash)) {
				throw ApiException.conflict("REQUEST_CONFLICT", "같은 요청 ID로 다른 요청이 이미 처리되었습니다.");
			}
			if (stored.expired()) {
				throw expired();
			}
			return mapper.readValue(stored.responseBody(), type);
		});
	}

	/** 7일 지나 응답을 비운 요청을 다시 보냈을 때. 이미 처리된 요청이라 다시 처리하지도 않는다. */
	static ApiException expired() {
		return ApiException.conflict("REQUEST_EXPIRED", "오래된 요청이라 결과를 다시 보여 줄 수 없어요. 화면을 새로 고쳐 주세요.");
	}

	public long begin(long userId, UUID requestId, String actionType, String requestHash) {
		return requests.insert(userId, requestId, actionType, requestHash);
	}

	public void complete(long actionRequestId, Object response) {
		requests.complete(actionRequestId, mapper.writeValueAsString(response));
	}
}
