package com.voicedeal.friend;

import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 친구와 게임 초대(/api/friends). 로그인한 회원만 쓴다(SecurityConfig의 /api 검사). 상태를 바꾸는 요청에는 CSRF 보호가 적용된다. */
@RestController
@Profile("!skeleton")
public class FriendController {

	public record InviteRequest(String game) {
	}

	private final FriendService friends;
	private final CurrentUserProvider currentUser;

	public FriendController(FriendService friends, CurrentUserProvider currentUser) {
		this.friends = friends;
		this.currentUser = currentUser;
	}

	@GetMapping("/api/friends")
	public FriendService.Overview overview(HttpServletRequest http) {
		return friends.overview(currentUser.requireUserId(http));
	}

	/** 화면이 15초마다 부른다. 접속 중 표시와 받은 요청·초대 알림, 받아들여진 초대로 방 데려가기에 쓴다. */
	@GetMapping("/api/friends/pulse")
	public FriendService.Pulse pulse(HttpServletRequest http) {
		return friends.pulse(currentUser.requireUserId(http));
	}

	@GetMapping("/api/friends/search")
	public List<FriendService.Found> search(HttpServletRequest http, @RequestParam(defaultValue = "") String nickname) {
		return friends.search(currentUser.requireUserId(http), nickname);
	}

	@PostMapping("/api/friends/{userId}/request")
	public Map<String, String> request(HttpServletRequest http, @PathVariable long userId) {
		return Map.of("relation", friends.request(currentUser.requireUserId(http), userId));
	}

	@PostMapping("/api/friends/{userId}/accept")
	public ResponseEntity<Void> accept(HttpServletRequest http, @PathVariable long userId) {
		friends.accept(currentUser.requireUserId(http), userId);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/api/friends/{userId}/decline")
	public ResponseEntity<Void> decline(HttpServletRequest http, @PathVariable long userId) {
		friends.decline(currentUser.requireUserId(http), userId);
		return ResponseEntity.noContent().build();
	}

	/** 친구 삭제 또는 보낸 요청 취소. */
	@PostMapping("/api/friends/{userId}/remove")
	public ResponseEntity<Void> remove(HttpServletRequest http, @PathVariable long userId) {
		friends.remove(currentUser.requireUserId(http), userId);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/api/friends/{userId}/invite")
	public FriendService.Invite invite(HttpServletRequest http, @PathVariable long userId, @RequestBody InviteRequest body) {
		return friends.invite(currentUser.requireUserId(http), userId, body.game());
	}

	@PostMapping("/api/friends/invites/{id}/accept")
	public FriendService.Started acceptInvite(HttpServletRequest http, @PathVariable long id) {
		return friends.acceptInvite(currentUser.requireUserId(http), id);
	}

	@PostMapping("/api/friends/invites/{id}/decline")
	public ResponseEntity<Void> declineInvite(HttpServletRequest http, @PathVariable long id) {
		friends.closeInvite(currentUser.requireUserId(http), id, false);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/api/friends/invites/{id}/cancel")
	public ResponseEntity<Void> cancelInvite(HttpServletRequest http, @PathVariable long id) {
		friends.closeInvite(currentUser.requireUserId(http), id, true);
		return ResponseEntity.noContent().build();
	}
}
