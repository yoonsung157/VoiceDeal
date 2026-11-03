package com.voicedeal.holdem;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 텍사스 홀덤 방·판 API. 알림은 세븐 포커 WebSocket을 함께 쓴다. */
@RestController
@Profile("!skeleton")
public class HoldemController {

	private final CurrentUserProvider currentUser;
	private final HoldemService holdem;

	public HoldemController(CurrentUserProvider currentUser, HoldemService holdem) {
		this.currentUser = currentUser;
		this.holdem = holdem;
	}

	@GetMapping("/api/holdem/rooms")
	public HoldemService.RoomList rooms(HttpServletRequest http) {
		return holdem.rooms(currentUser.requireUserId(http));
	}

	@PostMapping("/api/holdem/rooms")
	public HoldemService.RoomView create(@RequestBody HoldemService.CreateRoomRequest request,
			HttpServletRequest http) {
		return holdem.createRoom(currentUser.requireUserId(http), request);
	}

	@GetMapping("/api/holdem/rooms/{roomId}")
	public HoldemService.RoomView room(@PathVariable long roomId, HttpServletRequest http) {
		return holdem.room(currentUser.requireUserId(http), roomId);
	}

	@PostMapping("/api/holdem/rooms/{roomId}/join")
	public HoldemService.RoomView join(@PathVariable long roomId,
			@RequestBody HoldemService.RoomRequest request, HttpServletRequest http) {
		return holdem.join(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/holdem/rooms/{roomId}/leave")
	public HoldemService.RoomView leave(@PathVariable long roomId,
			@RequestBody HoldemService.RoomRequest request, HttpServletRequest http) {
		return holdem.leave(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/holdem/rooms/{roomId}/start")
	public HoldemService.RoomView start(@PathVariable long roomId,
			@RequestBody HoldemService.RoomRequest request, HttpServletRequest http) {
		return holdem.start(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/holdem/rounds/{roundId}/actions")
	public HoldemService.RoomView act(@PathVariable long roundId,
			@RequestBody HoldemService.ActionRequest request, HttpServletRequest http) {
		return holdem.act(currentUser.requireUserId(http), roundId, request);
	}
}
