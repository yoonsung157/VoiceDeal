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
			return mapper.readValue(stored.responseBody(), type);
		});
	}

	public long begin(long userId, UUID requestId, String actionType, String requestHash) {
		return requests.insert(userId, requestId, actionType, requestHash);
	}

	public void complete(long actionRequestId, Object response) {
		requests.complete(actionRequestId, mapper.writeValueAsString(response));
	}
}
