package com.voicedeal.ultimateholdem;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 얼티밋 홀덤 베팅(자리마다 한 행: 앤티·블라인드·플레이·트립스)과 서버 전용 판 상태. */
@Repository
@Profile("!skeleton")
public class UltimateHoldemRepository {

	private final JdbcClient jdbc;

	public UltimateHoldemRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insertBet(long roundId, long sessionPlayerId, UltimateHoldemRules.Spot spot, long stake) {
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

	public long betId(long roundId, UltimateHoldemRules.Spot spot) {
		return jdbc.sql("SELECT id FROM bets WHERE round_id = :roundId AND target = :target")
				.param("roundId", roundId)
				.param("target", spot.target())
				.query(Long.class)
				.single();
	}

	public void settleBet(long betId, String outcome, long payout) {
		jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = :outcome, payout_amount = :payout, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("outcome", outcome)
				.param("payout", payout)
				.param("id", betId)
				.update();
	}

	public void insertState(long roundId, String phase, String stateJson) {
		jdbc.sql("""
				INSERT INTO ultimate_holdem_rounds (round_id, phase, state) VALUES (:roundId, :phase, CAST(:state AS jsonb))
				""")
				.param("roundId", roundId)
				.param("phase", phase)
				.param("state", stateJson)
				.update();
	}

	public void updateState(long roundId, String phase, String stateJson) {
		jdbc.sql("""
				UPDATE ultimate_holdem_rounds SET phase = :phase, state = CAST(:state AS jsonb), last_action_at = now()
				WHERE round_id = :roundId
				""")
				.param("roundId", roundId)
				.param("phase", phase)
				.param("state", stateJson)
				.update();
	}

	/** 이 세션의 진행 중인 판 중 마지막 행동이 idleHours시간보다 오래된 판. */
	public Optional<Long> idleRoundId(long sessionId, int idleHours) {
		return jdbc.sql("""
				SELECT r.id FROM game_rounds r JOIN ultimate_holdem_rounds u ON u.round_id = r.id
				WHERE r.session_id = :sessionId AND r.status = 'IN_PROGRESS'
					AND u.last_action_at < now() - make_interval(hours => :hours)
				""")
				.param("sessionId", sessionId)
				.param("hours", idleHours)
				.query(Long.class)
				.optional();
	}

	public Optional<String> state(long roundId) {
		return jdbc.sql("SELECT state::text FROM ultimate_holdem_rounds WHERE round_id = :roundId")
				.param("roundId", roundId)
				.query(String.class)
				.optional();
	}
}
