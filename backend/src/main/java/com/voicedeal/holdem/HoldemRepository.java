package com.voicedeal.holdem;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.voicedeal.poker.PokerTableRepository;

/** 홀덤 방(game_sessions + holdem_rooms), 좌석, 판 상태, 베팅, 팟(나눠 받은 몫 포함). 공통 부분은 {@link PokerTableRepository}에 있다. */
@Repository
@Profile("!skeleton")
public class HoldemRepository extends PokerTableRepository {

	public HoldemRepository(JdbcClient jdbc) {
		super(jdbc, "HOLDEM", "holdem", true);
	}

	public void setButton(long roomId, int seatNo) {
		jdbc.sql("UPDATE holdem_rooms SET button_seat_no = :seat WHERE session_id = :id")
				.param("seat", seatNo)
				.param("id", roomId)
				.update();
	}

	/** 팟을 나눠 받은 사람과 받은 금액. 무승부면 한 팟에 여러 줄이다. */
	public void insertPotWinner(long roundId, int potNo, long winnerPlayerId, long share) {
		jdbc.sql("""
				INSERT INTO holdem_pot_winners (round_id, pot_no, session_player_id, share)
				VALUES (:roundId, :potNo, :winner, :share)
				""")
				.param("roundId", roundId)
				.param("potNo", potNo)
				.param("winner", winnerPlayerId)
				.param("share", share)
				.update();
	}
}
