package com.voicedeal.dragontiger;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class DragonTigerRepository {

	private final JdbcClient jdbc;

	public DragonTigerRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insertBet(long roundId, long sessionPlayerId, DragonTigerSpot spot, long stake) {
		return jdbc.sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status)
				VALUES (:roundId, :sessionPlayerId, :target, :stake, 'ACCEPTED')
				RETURNING id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.param("target", spot.target())
				.param("stake", stake)
				.query(Long.class)
				.single();
	}

	/** 절반 반환(HALF)은 bets.outcome 제약(WIN·LOSE·PUSH)에 맞춰 LOSE와 지급액으로 남긴다. */
	public void settleBet(long betId, DragonTigerGame.Outcome outcome, long payout) {
		jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = :outcome, payout_amount = :payout, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("outcome", outcome == DragonTigerGame.Outcome.WIN ? "WIN" : "LOSE")
				.param("payout", payout)
				.param("id", betId)
				.update();
	}

	public void insertResult(long roundId, DragonTigerGame.Round round) {
		jdbc.sql("""
				INSERT INTO dragon_tiger_results (round_id, dragon_suit, dragon_rank, tiger_suit, tiger_rank, winner)
				VALUES (:roundId, :dragonSuit, :dragonRank, :tigerSuit, :tigerRank, :winner)
				""")
				.param("roundId", roundId)
				.param("dragonSuit", round.dragon().suit().name())
				.param("dragonRank", round.dragonRank())
				.param("tigerSuit", round.tiger().suit().name())
				.param("tigerRank", round.tigerRank())
				.param("winner", round.winner().name())
				.update();
	}
}
