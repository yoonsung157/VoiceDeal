package com.voicedeal.slot;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class SlotRepository {

	static final String TARGET = "SLOT";

	private final JdbcClient jdbc;

	public SlotRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insertBet(long roundId, long sessionPlayerId, long stake) {
		return jdbc.sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status)
				VALUES (:roundId, :sessionPlayerId, :target, :stake, 'ACCEPTED')
				RETURNING id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.param("target", TARGET)
				.param("stake", stake)
				.query(Long.class)
				.single();
	}

	public void settleBet(long betId, SlotMachine.Outcome outcome, long payout) {
		jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = :outcome, payout_amount = :payout, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("outcome", outcome.name())
				.param("payout", payout)
				.param("id", betId)
				.update();
	}

	public void insertResult(long roundId, String stopsJson, String reelsJson, String lineWinsJson,
			int totalMultiplier) {
		jdbc.sql("""
				INSERT INTO slot_results (round_id, stops, reels, line_wins, total_multiplier)
				VALUES (:roundId, CAST(:stops AS jsonb), CAST(:reels AS jsonb), CAST(:lineWins AS jsonb), :total)
				""")
				.param("roundId", roundId)
				.param("stops", stopsJson)
				.param("reels", reelsJson)
				.param("lineWins", lineWinsJson)
				.param("total", totalMultiplier)
				.update();
	}
}
