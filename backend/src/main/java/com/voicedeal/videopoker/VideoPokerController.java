package com.voicedeal.videopoker;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 버튼과 음성 명령이 함께 쓰는 비디오 포커 API. 한 판이 카드 받기 → 바꾸기로 진행된다. */
@RestController
@Profile("!skeleton")
public class VideoPokerController {

	private final CurrentUserProvider currentUser;
	private final VideoPokerService videoPoker;

	public VideoPokerController(CurrentUserProvider currentUser, VideoPokerService videoPoker) {
		this.currentUser = currentUser;
		this.videoPoker = videoPoker;
	}

	@GetMapping("/api/video-poker/state")
	public VideoPokerService.StateResponse state(HttpServletRequest http) {
		return videoPoker.state(currentUser.requireUserId(http));
	}

	@PostMapping("/api/video-poker/rounds")
	public VideoPokerService.RoundView deal(@RequestBody VideoPokerService.DealRequest request, HttpServletRequest http) {
		return videoPoker.deal(currentUser.requireUserId(http), request);
	}

	@PostMapping("/api/video-poker/rounds/{roundId}/draw")
	public VideoPokerService.RoundView draw(@PathVariable long roundId, @RequestBody VideoPokerService.DrawRequest request,
			HttpServletRequest http) {
		return videoPoker.draw(currentUser.requireUserId(http), roundId, request);
	}
}
