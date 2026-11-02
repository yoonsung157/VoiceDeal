package com.voicedeal.roulette;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class RouletteRepository {

	static final String TARGET = "ROULETTE";

	private final JdbcClient jdbc;

	public RouletteRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** 한 판의 여러 자리는 합계 하나로 bets 한 줄에 담고, 자리별 내용은 roulette_results에 둔다. */
	public long insertBet(long roundId, long sessionPlayerId, long total) {
		return jdbc.sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status)
				VALUES (:roundId, :sessionPlayerId, :target, :stake, 'ACCEPTED')
				RETURNING id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.param("target", TARGET)
				.param("stake", total)
				.query(Long.class)
				.single();
	}

	public void settleBet(long betId, RouletteWheel.Outcome outcome, long payout) {
		jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = :outcome, payout_amount = :payout, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("outcome", outcome.name())
				.param("payout", payout)
				.param("id", betId)
				.update();
	}

	public void insertResult(long roundId, int number, String betsJson, long totalPayout) {
		jdbc.sql("""
				INSERT INTO roulette_results (round_id, winning_number, bets, total_payout)
				VALUES (:roundId, :number, CAST(:bets AS jsonb), :payout)
				""")
				.param("roundId", roundId)
				.param("number", number)
				.param("bets", betsJson)
				.param("payout", totalPayout)
				.update();
	}
}
