package com.voicedeal.raccoonhunt;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 너구리 찾기 API. */
@RestController
@Profile("!skeleton")
public class RaccoonHuntController {

	private final CurrentUserProvider currentUser;
	private final RaccoonHuntRoundService rounds;

	public RaccoonHuntController(CurrentUserProvider currentUser, RaccoonHuntRoundService rounds) {
		this.currentUser = currentUser;
		this.rounds = rounds;
	}

	@GetMapping("/api/raccoon-hunt/state")
	public RaccoonHuntRoundService.StateResponse state(HttpServletRequest http) {
		return rounds.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/raccoon-hunt/rounds")
	public RaccoonHuntRoundService.HuntResponse hunt(@RequestBody RaccoonHuntRoundService.HuntRequest request,
			HttpServletRequest http) {
		return rounds.hunt(currentUser.requireUserId(http), request);
	}
}
