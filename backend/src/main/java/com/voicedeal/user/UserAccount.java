package com.voicedeal.user;

public record UserAccount(long id, String loginId, String nickname, String passwordHash, long chipBalance, String status) {

	public boolean isActive() {
		return "ACTIVE".equals(status);
	}
}
