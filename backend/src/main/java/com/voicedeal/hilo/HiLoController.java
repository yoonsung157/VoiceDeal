package com.voicedeal.hilo;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 하이로우 방과 판 API(선언 포함). 다른 사람의 행동은 방 상태 조회로 받는다(WebSocket 알림은 다음 작업). */
@RestController
@Profile("!skeleton")
public class HiLoController {

	private final CurrentUserProvider currentUser;
	private final HiLoService poker;

	public HiLoController(CurrentUserProvider currentUser, HiLoService poker) {
		this.currentUser = currentUser;
		this.poker = poker;
	}

	@GetMapping("/api/hilo/rooms")
	public HiLoService.RoomList rooms(HttpServletRequest http) {
		return poker.rooms(currentUser.requireUserId(http));
	}

	@PostMapping("/api/hilo/rooms")
	public HiLoService.RoomView create(@RequestBody HiLoService.CreateRoomRequest request,
			HttpServletRequest http) {
		return poker.createRoom(currentUser.requireUserId(http), request);
	}

	@GetMapping("/api/hilo/rooms/{roomId}")
	public HiLoService.RoomView room(@PathVariable long roomId, HttpServletRequest http) {
		return poker.room(currentUser.requireUserId(http), roomId);
	}

	@PostMapping("/api/hilo/rooms/{roomId}/join")
	public HiLoService.RoomView join(@PathVariable long roomId,
			@RequestBody HiLoService.RoomRequest request, HttpServletRequest http) {
		return poker.join(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/hilo/rooms/{roomId}/leave")
	public HiLoService.RoomView leave(@PathVariable long roomId,
			@RequestBody HiLoService.RoomRequest request, HttpServletRequest http) {
		return poker.leave(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/hilo/rooms/{roomId}/start")
	public HiLoService.RoomView start(@PathVariable long roomId,
			@RequestBody HiLoService.RoomRequest request, HttpServletRequest http) {
		return poker.start(currentUser.requireUserId(http), roomId, request);
	}

	@PostMapping("/api/hilo/rounds/{roundId}/choice")
	public HiLoService.RoomView choose(@PathVariable long roundId,
			@RequestBody HiLoService.ChoiceRequest request, HttpServletRequest http) {
		return poker.choose(currentUser.requireUserId(http), roundId, request);
	}

	@PostMapping("/api/hilo/rounds/{roundId}/declare")
	public HiLoService.RoomView declare(@PathVariable long roundId, @RequestBody HiLoService.DeclareRequest request,
			HttpServletRequest http) {
		return poker.declare(currentUser.requireUserId(http), roundId, request);
	}

	@PostMapping("/api/hilo/rounds/{roundId}/actions")
	public HiLoService.RoomView act(@PathVariable long roundId,
			@RequestBody HiLoService.ActionRequest request, HttpServletRequest http) {
		return poker.act(currentUser.requireUserId(http), roundId, request);
	}
}
