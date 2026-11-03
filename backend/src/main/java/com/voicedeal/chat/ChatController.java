package com.voicedeal.chat;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.CurrentUserProvider;

import jakarta.servlet.http.HttpServletRequest;

/** 게임 화면 채팅 API. 알림은 {@code /api/chat/ws?channel=...}의 {@code chat-changed}다. */
@RestController
@Profile("!skeleton")
public class ChatController {

	private final CurrentUserProvider currentUser;
	private final ChatService chat;

	public ChatController(CurrentUserProvider currentUser, ChatService chat) {
		this.currentUser = currentUser;
		this.chat = chat;
	}

	@GetMapping("/api/chat")
	public ChatService.Page read(@RequestParam String channel, @RequestParam(required = false) Long after,
			HttpServletRequest http) {
		return chat.read(currentUser.requireUserId(http), channel, after);
	}

	@PostMapping("/api/chat")
	public ChatService.Message send(@RequestBody ChatService.SendRequest request, HttpServletRequest http) {
		return chat.send(currentUser.requireUserId(http), request);
	}

	// 숫자만 받는다. 그렇지 않으면 같은 아래 주소인 WebSocket(/api/chat/ws)을 이 주소가 가로챈다.
	@DeleteMapping("/api/chat/{id:[0-9]+}")
	public ResponseEntity<Void> delete(@PathVariable long id, HttpServletRequest http) {
		chat.delete(currentUser.requireUserId(http), id);
		return ResponseEntity.noContent().build();
	}
}
