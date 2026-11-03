package com.voicedeal.raccoonrace;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 너구리 경주 공유 테이블 API. 알림은 공유 테이블 WebSocket({@code /api/live-tables/ws?game=RACCOON_RACE})으로 받는다. */
@RestController
@Profile("!skeleton")
public class RaceController {

	private final CurrentUserProvider currentUser;
	private final RaceService race;

	public RaceController(CurrentUserProvider currentUser, RaceService race) {
		this.currentUser = currentUser;
		this.race = race;
	}

	@GetMapping("/api/raccoon-race/table")
	public RaceService.TableView view(HttpServletRequest http) {
		return race.view(currentUser.requireUserId(http));
	}

	@PostMapping("/api/raccoon-race/table/bets")
	public RaceService.PlaceResponse place(@RequestBody RaceService.PlaceRequest request, HttpServletRequest http) {
		return race.place(currentUser.requireUserId(http), request);
	}

	@PostMapping("/api/raccoon-race/table/cancel")
	public RaceService.PlaceResponse cancel(@RequestBody RaceService.RoundRequest request, HttpServletRequest http) {
		return race.cancel(currentUser.requireUserId(http), request);
	}
}
