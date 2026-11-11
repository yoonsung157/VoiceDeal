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

	private static final String ACCOUNT_COLUMNS = "id, login_id, nickname, password_hash, chip_balance, status, role, card_back, dealer, name_frame, name_color, table_felt";

	public long create(String loginId, String nickname, String passwordHash) {
		return jdbc.sql("""
				INSERT INTO users (login_id, nickname, password_hash)
				VALUES (:loginId, :nickname, :passwordHash)
				RETURNING id""")
				.param("loginId", loginId)
				.param("nickname", nickname)
				.param("passwordHash", passwordHash)
				.query(Long.class)
				.single();
	}

	/** 주소별 트랜잭션 잠금을 잡고 최근 24시간에 그 주소로 가입한 계정 수를 센다. */
	public int lockSignupIpAndCountRecent(String signupIp) {
		jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('signup-ip:' || :ip, 0))").param("ip", signupIp).query(Object.class).single();
		return jdbc.sql("SELECT count(*) FROM users WHERE signup_ip = :ip AND created_at > now() - interval '24 hours'")
				.param("ip", signupIp)
				.query(Integer.class)
				.single();
	}

	public void recordSignupIp(long userId, String signupIp) {
		jdbc.sql("UPDATE users SET signup_ip = :ip WHERE id = :id").param("ip", signupIp).param("id", userId).update();
	}

	public Optional<UserAccount> findByLoginId(String loginId) {
		return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM users WHERE login_id = :loginId")
				.param("loginId", loginId)
				.query(UserAccount.class)
				.optional();
	}

	public Optional<UserAccount> findAccount(long userId) {
		return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM users WHERE id = :id")
				.param("id", userId)
				.query(UserAccount.class)
				.optional();
	}

	/** 계정 정보 변경도 잔액 변경과 같은 사용자 행 잠금을 먼저 잡는다. */
	public Optional<UserAccount> lockAccount(long userId) {
		return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM users WHERE id = :id FOR UPDATE")
				.param("id", userId)
				.query(UserAccount.class)
				.optional();
	}

	public void updateNickname(long userId, String nickname) {
		jdbc.sql("UPDATE users SET nickname = :nickname, updated_at = now() WHERE id = :id")
				.param("nickname", nickname)
				.param("id", userId)
				.update();
	}

	public void updatePasswordHash(long userId, String passwordHash) {
		jdbc.sql("UPDATE users SET password_hash = :passwordHash, updated_at = now() WHERE id = :id")
				.param("passwordHash", passwordHash)
				.param("id", userId)
				.update();
	}

	public void withdraw(long userId) {
		jdbc.sql("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = now(), updated_at = now() WHERE id = :id")
				.param("id", userId)
				.update();
		cancelPendingInvites(userId);
	}

	/**
	 * 정지·탈퇴한 회원이 보냈거나 받은 기다리는 게임 초대를 취소한다. 남겨 두면 친구가 수락해 정지된 회원이 방장인 방이
	 * 만들어질 수 있었다(2026-11-11 점검 ⑥).
	 */
	public void cancelPendingInvites(long userId) {
		jdbc.sql("""
				UPDATE game_invites SET status = 'CANCELLED', responded_at = now()
				WHERE status = 'PENDING' AND (from_user_id = :id OR to_user_id = :id)
				""")
				.param("id", userId)
				.update();
	}

	/** 잠금 순서의 첫 단계. 같은 사용자의 게임·충전 요청은 이 행 잠금으로 직렬화된다. */
	public Optional<Long> lockBalance(long userId) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = :id FOR UPDATE")
				.param("id", userId)
				.query(Long.class)
				.optional();
	}

	/** 같은 사용자의 진행 중인 쓰기 트랜잭션이 끝날 때까지 기다린다. 공유 잠금이라 조회끼리는 막지 않는다. */
	public void awaitPendingWrites(long userId) {
		jdbc.sql("SELECT id FROM users WHERE id = :id FOR SHARE").param("id", userId).query(Long.class).optional();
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
