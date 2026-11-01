package com.voicedeal.sevenpoker;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 세븐 포커 방과 판 API. 다른 사람의 행동은 방 상태 조회로 받는다(WebSocket 알림은 다음 작업). */
@RestController
@Profile("!skeleton")
public class SevenPokerController {

	private final CurrentUserProvider currentUser;
	private final SevenPokerService poker;

	public SevenPokerController(CurrentUserProvider currentUser, SevenPokerService poker) {
		this.currentUser = currentUser;
		this.poker = poker;
	}

	@GetMapping("/api/seven-poker/rooms")
	public SevenPokerService.RoomList rooms(HttpServletRequest http) {
		return poker.rooms(currentUser.requireUserId(http));
	}

	@PostMapping("/api/seven-poker/rooms")
	public SevenPokerService.RoomView create(@RequestBody SevenPokerService.CreateRoomRequest request,
			HttpServletRequest http) {
		return poker.createRoom(currentUser.requireUserId(http), request);
	}

	@GetMapping("/api/seven-poker/rooms/{roomId}")
	public SevenPokerService.RoomView room(@PathVariable long roomId, HttpServletRequest http) {
		return poker.room(currentUser.requireUserId(http), roomId);
	}

	@PostMapping("/api/seven-poker/rooms/{roomId}/join")
	public SevenPokerService.RoomView join(@PathVariable long roomId,
			@RequestBody SevenPokerService.RoomRequest request, HttpServletRequest http) {
		return poker.join(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/seven-poker/rooms/{roomId}/leave")
	public SevenPokerService.RoomView leave(@PathVariable long roomId,
			@RequestBody SevenPokerService.RoomRequest request, HttpServletRequest http) {
		return poker.leave(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/seven-poker/rooms/{roomId}/start")
	public SevenPokerService.RoomView start(@PathVariable long roomId,
			@RequestBody SevenPokerService.RoomRequest request, HttpServletRequest http) {
		return poker.start(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/seven-poker/rounds/{roundId}/choice")
	public SevenPokerService.RoomView choose(@PathVariable long roundId,
			@RequestBody SevenPokerService.ChoiceRequest request, HttpServletRequest http) {
		return poker.choose(currentUser.requireUserId(http), roundId, request);
	}

	@PostMapping("/api/seven-poker/rounds/{roundId}/actions")
	public SevenPokerService.RoomView act(@PathVariable long roundId,
			@RequestBody SevenPokerService.ActionRequest request, HttpServletRequest http) {
		return poker.act(currentUser.requireUserId(http), roundId, request);
	}
}
