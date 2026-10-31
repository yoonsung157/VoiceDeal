package com.voicedeal.user;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 임시 개발용 사용자 생성. 로그인 확정 후 가입 흐름으로 교체한다. */
@RestController
@Profile("dev & !skeleton")
public class DevUserController {

	public record CreateUserRequest(String nickname) {
	}

	private final UserService users;

	public DevUserController(UserService users) {
		this.users = users;
	}

	@PostMapping("/api/dev/users")
	public UserService.CreatedUser create(@RequestBody CreateUserRequest request) {
		return users.create(request.nickname());
	}
}
