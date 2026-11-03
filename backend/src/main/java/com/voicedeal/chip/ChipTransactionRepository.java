package com.voicedeal.chip;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class ChipTransactionRepository {

	private final JdbcClient jdbc;

	public ChipTransactionRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** since 이후(포함) 무료 충전 횟수. 하루 4번 제한에 쓴다. */
	public int countTopUpsSince(long userId, java.time.OffsetDateTime since) {
		return jdbc.sql("SELECT count(*) FROM chip_transactions WHERE user_id = :userId AND type = 'TOP_UP' AND created_at >= :since")
				.param("userId", userId)
				.param("since", since)
				.query(Integer.class)
				.single();
	}

	public void insert(long userId, long actionRequestId, Long betId, ChipTransactionType type, long amount,
			long balanceAfter) {
		jdbc.sql("""
				INSERT INTO chip_transactions (user_id, action_request_id, bet_id, type, amount, balance_after)
				VALUES (:userId, :actionRequestId, :betId, :type, :amount, :balanceAfter)
				""")
				.param("userId", userId)
				.param("actionRequestId", actionRequestId)
				.param("betId", betId, java.sql.Types.BIGINT)
				.param("type", type.name())
				.param("amount", amount)
				.param("balanceAfter", balanceAfter)
				.update();
	}
}
