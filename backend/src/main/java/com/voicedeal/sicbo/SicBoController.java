package com.voicedeal.sicbo;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 다이사이 굴리기 API. */
@RestController
@Profile("!skeleton")
public class SicBoController {

	private final CurrentUserProvider currentUser;
	private final SicBoRollService rolls;

	public SicBoController(CurrentUserProvider currentUser, SicBoRollService rolls) {
		this.currentUser = currentUser;
		this.rolls = rolls;
	}

	@GetMapping("/api/sic-bo/state")
	public SicBoRollService.StateResponse state(HttpServletRequest http) {
		return rolls.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/sic-bo/rolls")
	public SicBoRollService.RollResponse roll(@RequestBody SicBoRollService.RollRequest request,
			HttpServletRequest http) {
		return rolls.roll(currentUser.requireUserId(http), request);
	}
}
