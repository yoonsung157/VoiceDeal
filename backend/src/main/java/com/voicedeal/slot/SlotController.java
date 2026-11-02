package com.voicedeal.slot;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 슬롯 스핀 API. */
@RestController
@Profile("!skeleton")
public class SlotController {

	private final CurrentUserProvider currentUser;
	private final SlotSpinService spins;

	public SlotController(CurrentUserProvider currentUser, SlotSpinService spins) {
		this.currentUser = currentUser;
		this.spins = spins;
	}

	@GetMapping("/api/slot/state")
	public SlotSpinService.StateResponse state(HttpServletRequest http) {
		return spins.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/slot/spins")
	public SlotSpinService.SpinResponse spin(@RequestBody SlotSpinService.SpinRequest request, HttpServletRequest http) {
		return spins.spin(currentUser.requireUserId(http), request);
	}
}
