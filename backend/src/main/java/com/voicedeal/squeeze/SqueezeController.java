package com.voicedeal.squeeze;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 바카라(스퀴즈)·드래곤타이거(스퀴즈) API. */
@RestController
@Profile("!skeleton")
public class SqueezeController {

	private final CurrentUserProvider currentUser;
	private final SqueezeService squeeze;

	public SqueezeController(CurrentUserProvider currentUser, SqueezeService squeeze) {
		this.currentUser = currentUser;
		this.squeeze = squeeze;
	}

	/** game은 baccarat 또는 dragon-tiger. */
	@GetMapping("/api/squeeze/{game}/state")
	public SqueezeService.StateResponse state(@PathVariable String game, HttpServletRequest http) {
		return squeeze.state(currentUser.requireUserId(http), game);
	}

	@PostMapping("/api/squeeze/baccarat/rounds")
	public SqueezeService.BaccaratResponse baccarat(@RequestBody SqueezeService.BaccaratRequest request,
			HttpServletRequest http) {
		return squeeze.baccarat(currentUser.requireUserId(http), request);
	}

	@PostMapping("/api/squeeze/dragon-tiger/rounds")
	public SqueezeService.DragonTigerResponse dragonTiger(@RequestBody SqueezeService.DragonTigerRequest request,
			HttpServletRequest http) {
		return squeeze.dragonTiger(currentUser.requireUserId(http), request);
	}
}
