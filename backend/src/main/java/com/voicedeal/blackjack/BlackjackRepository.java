package com.voicedeal.blackjack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 블랙잭 베팅(걸린 금액마다 한 행)과 서버 전용 판 상태. */
@Repository
@Profile("!skeleton")
public class BlackjackRepository {

	public record Bet(long id, long stake) {
	}

	private final JdbcClient jdbc;

	public BlackjackRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insertBet(long roundId, long sessionPlayerId, String target, long stake) {
		return jdbc.sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status)
				VALUES (:roundId, :sessionPlayerId, :target, :stake, 'ACCEPTED')
				RETURNING id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.param("target", target)
				.param("stake", stake)
				.query(Long.class)
				.single();
	}

	/** 대상(HAND_1 등) 순서대로 돌려준다. */
	public Map<String, Bet> bets(long roundId) {
		Map<String, Bet> bets = new LinkedHashMap<>();
		jdbc.sql("SELECT id, target, stake_amount FROM bets WHERE round_id = :roundId ORDER BY id")
				.param("roundId", roundId)
				.query((rs, n) -> Map.entry(rs.getString("target"), new Bet(rs.getLong("id"), rs.getLong("stake_amount"))))
				.list()
				.forEach(row -> bets.put(row.getKey(), row.getValue()));
		return bets;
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

	public void insertState(long roundId, BlackjackRound.Phase phase, String stateJson) {
		jdbc.sql("INSERT INTO blackjack_rounds (round_id, phase, state) VALUES (:roundId, :phase, CAST(:state AS jsonb))")
				.param("roundId", roundId)
				.param("phase", phase.name())
				.param("state", stateJson)
				.update();
	}

	public void updateState(long roundId, BlackjackRound.Phase phase, String stateJson) {
		jdbc.sql("""
				UPDATE blackjack_rounds SET phase = :phase, state = CAST(:state AS jsonb), last_action_at = now()
				WHERE round_id = :roundId
				""")
				.param("roundId", roundId)
				.param("phase", phase.name())
				.param("state", stateJson)
				.update();
	}

	/** 이 세션의 진행 중인 판 중 마지막 행동이 idleHours시간보다 오래된 판. */
	public Optional<Long> idleRoundId(long sessionId, int idleHours) {
		return jdbc.sql("""
				SELECT r.id FROM game_rounds r JOIN blackjack_rounds b ON b.round_id = r.id
				WHERE r.session_id = :sessionId AND r.status = 'IN_PROGRESS'
					AND b.last_action_at < now() - make_interval(hours => :hours)
				""")
				.param("sessionId", sessionId)
				.param("hours", idleHours)
				.query(Long.class)
				.optional();
	}

	public Optional<String> state(long roundId) {
		return jdbc.sql("SELECT state::text FROM blackjack_rounds WHERE round_id = :roundId")
				.param("roundId", roundId)
				.query(String.class)
				.optional();
	}
}
