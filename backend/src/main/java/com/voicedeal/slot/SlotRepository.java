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
