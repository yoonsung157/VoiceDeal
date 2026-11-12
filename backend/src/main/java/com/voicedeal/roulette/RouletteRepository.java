package com.voicedeal.roulette;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class RouletteRepository {

	/** 한 판의 여러 자리는 합계 하나로 bets 한 줄(target ROULETTE)에 담고, 자리별 내용은 roulette_results에 둔다. */
	static final String TARGET = "ROULETTE";

	private final JdbcClient jdbc;

	public RouletteRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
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
