package com.voicedeal.videopoker;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 비디오 포커 베팅(한 판에 한 행)과 서버 전용 판 상태. */
@Repository
@Profile("!skeleton")
public class VideoPokerRepository {

	static final String TARGET = "VIDEO_POKER";

	public record Bet(long id, long stake) {
	}

	private final JdbcClient jdbc;

	public VideoPokerRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insertBet(long roundId, long sessionPlayerId, long stake) {
		return jdbc.sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status)
				VALUES (:roundId, :sessionPlayerId, :target, :stake, 'ACCEPTED')
				RETURNING id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.param("target", TARGET)
				.param("stake", stake)
				.query(Long.class)
				.single();
	}

	public Bet bet(long roundId) {
		return jdbc.sql("SELECT id, stake_amount FROM bets WHERE round_id = :roundId AND target = :target")
				.param("roundId", roundId)
				.param("target", TARGET)
				.query((rs, n) -> new Bet(rs.getLong("id"), rs.getLong("stake_amount")))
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
		jdbc.sql("INSERT INTO video_poker_rounds (round_id, phase, state) VALUES (:roundId, :phase, CAST(:state AS jsonb))")
				.param("roundId", roundId)
				.param("phase", phase)
				.param("state", stateJson)
				.update();
	}

	public void updateState(long roundId, String phase, String stateJson) {
		jdbc.sql("""
				UPDATE video_poker_rounds SET phase = :phase, state = CAST(:state AS jsonb), last_action_at = now()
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
				SELECT r.id FROM game_rounds r JOIN video_poker_rounds v ON v.round_id = r.id
				WHERE r.session_id = :sessionId AND r.status = 'IN_PROGRESS'
					AND v.last_action_at < now() - make_interval(hours => :hours)
				""")
				.param("sessionId", sessionId)
				.param("hours", idleHours)
				.query(Long.class)
				.optional();
	}

	public Optional<String> state(long roundId) {
		return jdbc.sql("SELECT state::text FROM video_poker_rounds WHERE round_id = :roundId")
				.param("roundId", roundId)
				.query(String.class)
				.optional();
	}
}
