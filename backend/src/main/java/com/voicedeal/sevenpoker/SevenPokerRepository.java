package com.voicedeal.sevenpoker;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.voicedeal.poker.PokerTableRepository;

/** 세븐 포커 방(game_sessions + seven_poker_rooms), 좌석, 판 상태, 베팅, 팟. 공통 부분은 {@link PokerTableRepository}에 있다. */
@Repository
@Profile("!skeleton")
public class SevenPokerRepository extends PokerTableRepository {

	public SevenPokerRepository(JdbcClient jdbc) {
		super(jdbc, "SEVEN_POKER", "seven_poker", false);
	}

	/** 세븐 포커 팟은 받은 사람이 한 명이라 팟 줄에 함께 적는다. */
	public void insertPot(long roundId, int potNo, long amount, long fee, long winnerPlayerId) {
		jdbc.sql("""
				INSERT INTO seven_poker_pots (round_id, pot_no, amount, fee, winner_player_id)
				VALUES (:roundId, :potNo, :amount, :fee, :winner)
				""")
				.param("roundId", roundId)
				.param("potNo", potNo)
				.param("amount", amount)
				.param("fee", fee)
				.param("winner", winnerPlayerId)
				.update();
	}
}
