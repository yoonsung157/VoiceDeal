package com.voicedeal.chip;

import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.ApiException;
import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@Profile("!skeleton")
public class ChipController {

	public record BalanceResponse(long balance) {
	}

	public record TopUpRequest(UUID requestId) {
	}

	private final CurrentUserProvider currentUser;
	private final ChipService chips;

	public ChipController(CurrentUserProvider currentUser, ChipService chips) {
		this.currentUser = currentUser;
		this.chips = chips;
	}

	@GetMapping("/api/chips/balance")
	public BalanceResponse balance(HttpServletRequest http) {
		return new BalanceResponse(chips.balance(currentUser.requireUserId(http)));
	}

	@PostMapping("/api/chips/top-up")
	public ChipService.TopUpResponse topUp(@RequestBody TopUpRequest request, HttpServletRequest http) {
		long userId = currentUser.requireUserId(http);
		if (request.requestId() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
		}
		return chips.topUp(userId, request.requestId());
	}
}
