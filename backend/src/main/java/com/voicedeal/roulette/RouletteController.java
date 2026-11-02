package com.voicedeal.roulette;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 룰렛 API. */
@RestController
@Profile("!skeleton")
public class RouletteController {

	private final CurrentUserProvider currentUser;
	private final RouletteSpinService spins;

	public RouletteController(CurrentUserProvider currentUser, RouletteSpinService spins) {
		this.currentUser = currentUser;
		this.spins = spins;
	}

	@GetMapping("/api/roulette/state")
	public RouletteSpinService.StateResponse state(HttpServletRequest http) {
		return spins.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/roulette/spins")
	public RouletteSpinService.SpinResponse spin(@RequestBody RouletteSpinService.SpinRequest request,
			HttpServletRequest http) {
		return spins.spin(currentUser.requireUserId(http), request);
	}
}
