package com.voicedeal.raccoonhunt;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class RaccoonHuntRepository {

	private final JdbcClient jdbc;

	public RaccoonHuntRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** bets.target은 RH_CAVE_<번호>다. */
	public long insertBet(long roundId, long sessionPlayerId, int cave, long stake) {
		return jdbc.sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status)
				VALUES (:roundId, :sessionPlayerId, :target, :stake, 'ACCEPTED')
				RETURNING id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.param("target", "RH_CAVE_" + cave)
				.param("stake", stake)
				.query(Long.class)
				.single();
	}

	public void settleBet(long betId, RaccoonHuntGame.Outcome outcome, long payout) {
		jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = :outcome, payout_amount = :payout, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("outcome", outcome.name())
				.param("payout", payout)
				.param("id", betId)
				.update();
	}

	public void insertResult(long roundId, RaccoonHuntGame.Round round) {
		jdbc.sql("""
				INSERT INTO raccoon_hunt_results (round_id, entry_cave, exit_cave)
				VALUES (:roundId, :entryCave, :exitCave)
				""")
				.param("roundId", roundId)
				.param("entryCave", round.entryCave())
				.param("exitCave", round.exitCave())
				.update();
	}
}
