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

	/** bets.target 값. 고른 동굴 번호를 담는다. */
	static String target(int cave) {
		return "RH_CAVE_" + cave;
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
