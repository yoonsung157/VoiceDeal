package com.voicedeal.common;

import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.user.UserRepository;

import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 응답이 유실되거나 타임아웃된 요청의 결과를 같은 요청 ID로 확인한다. 404는 미처리(커밋되지 않음)를 뜻한다.
 * 같은 사용자의 요청이 아직 처리 중이면 끝날 때까지 기다린 뒤 조회해, 곧 커밋될 요청을 미처리로 답하지 않는다.
 */
@RestController
@Profile("!skeleton")
public class RequestLookupController {

	public record LookupResponse(UUID requestId, String actionType, JsonNode response) {
	}

	private final CurrentUserProvider currentUser;
	private final UserRepository users;
	private final ActionRequestRepository requests;
	private final ObjectMapper mapper;

	public RequestLookupController(CurrentUserProvider currentUser, UserRepository users, ActionRequestRepository requests,
			ObjectMapper mapper) {
		this.currentUser = currentUser;
		this.users = users;
		this.requests = requests;
		this.mapper = mapper;
	}

	@GetMapping("/api/requests/{requestId}")
	@Transactional
	public LookupResponse lookup(@PathVariable UUID requestId, HttpServletRequest http) {
		long userId = currentUser.requireUserId(http);
		users.awaitPendingWrites(userId);
		return requests.find(userId, requestId)
				.map(stored -> {
					if (stored.expired()) {
						throw IdempotentRequests.expired();
					}
					return new LookupResponse(requestId, stored.actionType(), mapper.readTree(stored.responseBody()));
				})
				.orElseThrow(() -> ApiException.notFound("REQUEST_NOT_FOUND", "처리된 요청이 없습니다."));
	}
}
