package com.voicedeal.user;

public record UserAccount(long id, String loginId, String nickname, String passwordHash, long chipBalance, String status, String role,
		String cardBack, String dealer, String nameFrame, String nameColor, String tableFelt) {

	public boolean isActive() {
		return "ACTIVE".equals(status);
	}
}
