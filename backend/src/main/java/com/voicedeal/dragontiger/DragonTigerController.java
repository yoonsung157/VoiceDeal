package com.voicedeal.dragontiger;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 드래곤 타이거 API. */
@RestController
@Profile("!skeleton")
public class DragonTigerController {

	private final CurrentUserProvider currentUser;
	private final DragonTigerRoundService rounds;

	public DragonTigerController(CurrentUserProvider currentUser, DragonTigerRoundService rounds) {
		this.currentUser = currentUser;
		this.rounds = rounds;
	}

	@GetMapping("/api/dragon-tiger/state")
	public DragonTigerRoundService.StateResponse state(HttpServletRequest http) {
		return rounds.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/dragon-tiger/rounds")
	public DragonTigerRoundService.DealResponse deal(@RequestBody DragonTigerRoundService.DealRequest request,
			HttpServletRequest http) {
		return rounds.deal(currentUser.requireUserId(http), request);
	}
}
