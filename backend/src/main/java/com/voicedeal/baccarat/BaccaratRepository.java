package com.voicedeal.baccarat;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class BaccaratRepository {

	private final JdbcClient jdbc;

	public BaccaratRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insertBet(long roundId, long sessionPlayerId, BaccaratSide target, long stake) {
		return jdbc.sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status)
				VALUES (:roundId, :sessionPlayerId, :target, :stake, 'ACCEPTED')
				RETURNING id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.param("target", target.name())
				.param("stake", stake)
				.query(Long.class)
				.single();
	}

	public void settleBet(long betId, Settlement settlement) {
		jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = :outcome, payout_amount = :payout, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("outcome", settlement.outcome().name())
				.param("payout", settlement.payoutAmount())
				.param("id", betId)
				.update();
	}

	public void insertResult(long roundId, String playerCardsJson, String bankerCardsJson, BaccaratResult result) {
		jdbc.sql("""
				INSERT INTO baccarat_results (round_id, player_cards, banker_cards, player_score, banker_score, winner)
				VALUES (:roundId, CAST(:playerCards AS jsonb), CAST(:bankerCards AS jsonb), :playerScore, :bankerScore, :winner)
				""")
				.param("roundId", roundId)
				.param("playerCards", playerCardsJson)
				.param("bankerCards", bankerCardsJson)
				.param("playerScore", result.playerScore())
				.param("bankerScore", result.bankerScore())
				.param("winner", result.winner().name())
				.update();
	}
}
