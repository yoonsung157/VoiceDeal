package com.voicedeal.baccarat;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 게임 실행 API. */
@RestController
@Profile("!skeleton")
public class BaccaratController {

	private final CurrentUserProvider currentUser;
	private final BaccaratRoundService rounds;

	public BaccaratController(CurrentUserProvider currentUser, BaccaratRoundService rounds) {
		this.currentUser = currentUser;
		this.rounds = rounds;
	}

	@GetMapping("/api/baccarat/state")
	public BaccaratRoundService.StateResponse state(HttpServletRequest http) {
		return rounds.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/baccarat/rounds")
	public BaccaratRoundService.RoundResponse start(@RequestBody BaccaratRoundService.StartRoundRequest request,
			HttpServletRequest http) {
		return rounds.start(currentUser.requireUserId(http), request);
	}
}
