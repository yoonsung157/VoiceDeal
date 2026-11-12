package com.voicedeal.hilo;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.voicedeal.poker.PokerTableRepository;

/** 하이로우 방(game_sessions + hilo_rooms), 좌석, 판 상태, 베팅, 팟(하이·로우 몫). 공통 부분은 {@link PokerTableRepository}에 있다. */
@Repository
@Profile("!skeleton")
public class HiLoRepository extends PokerTableRepository {

	public HiLoRepository(JdbcClient jdbc) {
		super(jdbc, "HILO", "hilo", false);
	}

	/** 팟을 받은 사람과 몫. side는 HIGH·LOW·ALL이다. 로우를 나눠 가지면 한 팟에 여러 줄이다. */
	public void insertPotShare(long roundId, int potNo, long playerId, String side, long share) {
		jdbc.sql("""
				INSERT INTO hilo_pot_winners (round_id, pot_no, session_player_id, side, share)
				VALUES (:roundId, :potNo, :player, :side, :share)
				""")
				.param("roundId", roundId)
				.param("potNo", potNo)
				.param("player", playerId)
				.param("side", side)
				.param("share", share)
				.update();
	}
}
