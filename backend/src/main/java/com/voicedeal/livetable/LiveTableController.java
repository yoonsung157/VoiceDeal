package com.voicedeal.livetable;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.ApiException;
import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 공유 테이블 API. 주소의 게임 이름은 baccarat·dragon-tiger다. */
@RestController
@Profile("!skeleton")
public class LiveTableController {

	private final CurrentUserProvider currentUser;
	private final LiveTableService tables;

	public LiveTableController(CurrentUserProvider currentUser, LiveTableService tables) {
		this.currentUser = currentUser;
		this.tables = tables;
	}

	@GetMapping("/api/{game:baccarat|dragon-tiger}/table")
	public LiveTableService.TableView view(@PathVariable String game, HttpServletRequest http) {
		return tables.view(gameType(game), currentUser.requireUserId(http));
	}

	@PostMapping("/api/{game:baccarat|dragon-tiger}/table/bets")
	public LiveTableService.PlaceResponse place(@PathVariable String game,
			@RequestBody LiveTableService.PlaceRequest request, HttpServletRequest http) {
		return tables.place(gameType(game), currentUser.requireUserId(http), request);
	}

	@PostMapping("/api/{game:baccarat|dragon-tiger}/table/cancel")
	public LiveTableService.PlaceResponse cancel(@PathVariable String game,
			@RequestBody LiveTableService.CancelRequest request, HttpServletRequest http) {
		return tables.cancel(gameType(game), currentUser.requireUserId(http), request);
	}

	static String gameType(String path) {
		return switch (path) {
			case "baccarat" -> "BACCARAT";
			case "dragon-tiger" -> "DRAGON_TIGER";
			default -> throw ApiException.notFound("TABLE_NOT_FOUND", "테이블을 찾을 수 없습니다.");
		};
	}
}
