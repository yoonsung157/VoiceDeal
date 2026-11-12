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

	/** 관리자가 그날(한국 시간 날짜) 더 준 무료 충전 횟수 합. */
	public int topUpBonusOn(long userId, java.time.LocalDate day) {
		return jdbc.sql("SELECT coalesce(sum(extra), 0) FROM admin_top_up_grants WHERE target_user_id = :userId AND grant_day = :day")
				.param("userId", userId)
				.param("day", day)
				.query(Integer.class)
				.single();
	}

	/** 거래 한 줄. amount는 부호 포함, balanceAfter는 이 줄 뒤 잔액이다. */
	public record Row(Long betId, ChipTransactionType type, long amount, long balanceAfter) {
	}

	/**
	 * 회원 잔액을 finalBalance로 쓰고 거래 줄들을 주어진 순서대로 넣는다. 둘을 DB 명령 하나로 보낸다(같은 트랜잭션 안의
	 * now()라 updated_at·created_at은 따로 쓸 때와 같다). 호출하는 쪽이 회원 줄을 잠근 상태여야 한다. ChipLedger만 부른다.
	 */
	void record(long userId, long actionRequestId, long finalBalance, java.util.List<Row> rows) {
		StringBuilder values = new StringBuilder();
		for (int i = 0; i < rows.size(); i++) {
			values.append(i == 0 ? "" : ", ").append("(:userId, :actionRequestId, :betId").append(i).append(", :type")
					.append(i).append(", :amount").append(i).append(", :balanceAfter").append(i).append(')');
		}
		var spec = jdbc.sql("""
				WITH balance AS (UPDATE users SET chip_balance = :finalBalance, updated_at = now() WHERE id = :userId)
				INSERT INTO chip_transactions (user_id, action_request_id, bet_id, type, amount, balance_after)
				VALUES\s""" + values)
				.param("userId", userId)
				.param("actionRequestId", actionRequestId)
				.param("finalBalance", finalBalance);
		for (int i = 0; i < rows.size(); i++) {
			Row row = rows.get(i);
			spec = spec.param("betId" + i, row.betId(), java.sql.Types.BIGINT)
					.param("type" + i, row.type().name())
					.param("amount" + i, row.amount())
					.param("balanceAfter" + i, row.balanceAfter());
		}
		spec.update();
	}

	/**
	 * 잔액을 balanceAfter로 쓰고 거래 한 줄을 넣은 뒤 그 거래 id를 돌려준다(DB 명령 하나). 다른 표가 거래를 가리킬 때 쓴다.
	 * 호출하는 쪽이 회원 줄을 잠근 상태여야 한다. ChipLedger만 부른다.
	 */
	long recordOne(long userId, long actionRequestId, ChipTransactionType type, long amount, long balanceAfter) {
		return jdbc.sql("""
				WITH balance AS (UPDATE users SET chip_balance = :balanceAfter, updated_at = now() WHERE id = :userId)
				INSERT INTO chip_transactions (user_id, action_request_id, type, amount, balance_after)
				VALUES (:userId, :actionRequestId, :type, :amount, :balanceAfter)
				RETURNING id
				""")
				.param("userId", userId)
				.param("actionRequestId", actionRequestId)
				.param("type", type.name())
				.param("amount", amount)
				.param("balanceAfter", balanceAfter)
				.query(Long.class)
				.single();
	}
}
