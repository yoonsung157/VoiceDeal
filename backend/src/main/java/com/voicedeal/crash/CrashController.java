package com.voicedeal.crash;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 크래시 공유 테이블 API. 알림은 공유 테이블 WebSocket({@code /api/live-tables/ws?game=CRASH})으로 받는다. */
@RestController
@Profile("!skeleton")
public class CrashController {

	private final CurrentUserProvider currentUser;
	private final CrashService crash;

	public CrashController(CurrentUserProvider currentUser, CrashService crash) {
		this.currentUser = currentUser;
		this.crash = crash;
	}

	@GetMapping("/api/crash/table")
	public CrashService.TableView view(HttpServletRequest http) {
		return crash.view(currentUser.requireUserId(http));
	}

	@PostMapping("/api/crash/table/bets")
	public CrashService.PlaceResponse place(@RequestBody CrashService.PlaceRequest request, HttpServletRequest http) {
		return crash.place(currentUser.requireUserId(http), request);
	}

	@PostMapping("/api/crash/table/cancel")
	public CrashService.PlaceResponse cancel(@RequestBody CrashService.RoundRequest request, HttpServletRequest http) {
		return crash.cancel(currentUser.requireUserId(http), request);
	}

	@PostMapping("/api/crash/table/cashout")
	public CrashService.CashoutResponse cashout(@RequestBody CrashService.RoundRequest request, HttpServletRequest http) {
		return crash.cashout(currentUser.requireUserId(http), request);
	}
}
