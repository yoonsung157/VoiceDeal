package com.voicedeal.user;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class UserRepository {

	private final JdbcClient jdbc;

	public UserRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long create(String nickname) {
		return jdbc.sql("INSERT INTO users (nickname) VALUES (:nickname) RETURNING id")
				.param("nickname", nickname)
				.query(Long.class)
				.single();
	}

	/** 잠금 순서의 첫 단계. 같은 사용자의 게임·충전 요청은 이 행 잠금으로 직렬화된다. */
	public Optional<Long> lockBalance(long userId) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = :id FOR UPDATE")
				.param("id", userId)
				.query(Long.class)
				.optional();
	}

	public Optional<Long> findBalance(long userId) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = :id")
				.param("id", userId)
				.query(Long.class)
				.optional();
	}

	public void updateBalance(long userId, long balance) {
		jdbc.sql("UPDATE users SET chip_balance = :balance, updated_at = now() WHERE id = :id")
				.param("balance", balance)
				.param("id", userId)
				.update();
	}
}
