package com.voicedeal.ultimateholdem;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 얼티밋 홀덤 API. */
@RestController
@Profile("!skeleton")
public class UltimateHoldemController {

	private final CurrentUserProvider currentUser;
	private final UltimateHoldemService holdem;

	public UltimateHoldemController(CurrentUserProvider currentUser, UltimateHoldemService holdem) {
		this.currentUser = currentUser;
		this.holdem = holdem;
	}

	@GetMapping("/api/ultimate-holdem/state")
	public UltimateHoldemService.StateResponse state(HttpServletRequest http) {
		return holdem.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/ultimate-holdem/rounds")
	public UltimateHoldemService.RoundView deal(@RequestBody UltimateHoldemService.DealRequest request,
			HttpServletRequest http) {
		return holdem.deal(currentUser.requireUserId(http), request);
	}

	@PostMapping("/api/ultimate-holdem/rounds/{roundId}/actions")
	public UltimateHoldemService.RoundView act(@PathVariable long roundId,
			@RequestBody UltimateHoldemService.ActionRequest request, HttpServletRequest http) {
		return holdem.act(currentUser.requireUserId(http), roundId, request);
	}
}
