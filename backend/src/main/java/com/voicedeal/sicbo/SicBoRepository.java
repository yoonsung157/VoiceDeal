package com.voicedeal.sicbo;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class SicBoRepository {

	private final JdbcClient jdbc;

	public SicBoRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public void insertResult(long roundId, List<Integer> dice) {
		jdbc.sql("""
				INSERT INTO sic_bo_results (round_id, die_1, die_2, die_3)
				VALUES (:roundId, :d1, :d2, :d3)
				""")
				.param("roundId", roundId)
				.param("d1", dice.get(0))
				.param("d2", dice.get(1))
				.param("d3", dice.get(2))
				.update();
	}
}
