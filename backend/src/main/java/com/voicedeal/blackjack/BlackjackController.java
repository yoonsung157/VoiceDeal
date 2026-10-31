package com.voicedeal.blackjack;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 블랙잭 API. 한 판이 시작 → 행동 여러 번으로 진행된다. */
@RestController
@Profile("!skeleton")
public class BlackjackController {

	private final CurrentUserProvider currentUser;
	private final BlackjackService blackjack;

	public BlackjackController(CurrentUserProvider currentUser, BlackjackService blackjack) {
		this.currentUser = currentUser;
		this.blackjack = blackjack;
	}

	@GetMapping("/api/blackjack/state")
	public BlackjackService.StateResponse state(HttpServletRequest http) {
		return blackjack.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/blackjack/rounds")
	public BlackjackService.RoundView start(@RequestBody BlackjackService.StartRequest request, HttpServletRequest http) {
		return blackjack.start(currentUser.requireUserId(http), request);
	}

	@PostMapping("/api/blackjack/rounds/{roundId}/actions")
	public BlackjackService.RoundView act(@PathVariable long roundId, @RequestBody BlackjackService.ActionRequest request,
			HttpServletRequest http) {
		return blackjack.act(currentUser.requireUserId(http), roundId, request);
	}
}
