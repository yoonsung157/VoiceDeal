package com.voicedeal.game;

import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.voicedeal.common.ApiException;

/** 게임 공통 세션·참여자·라운드. 초기에는 세션당 한 명(좌석 1)만 둔다. */
@Repository
@Profile("!skeleton")
public class GameSessionRepository {

	public record Seat(long sessionId, long sessionPlayerId) {
	}

	public record Round(long id, long sessionId, int roundNo, String status, long version) {
	}

	private final JdbcClient jdbc;

	public GameSessionRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<Seat> findOpenSeat(long userId, String gameType) {
		return jdbc.sql("""
				SELECT s.id AS session_id, sp.id AS session_player_id
				FROM game_sessions s JOIN session_players sp ON sp.session_id = s.id
				WHERE sp.user_id = :userId AND sp.left_at IS NULL AND s.status = 'OPEN' AND s.game_type = :gameType
				ORDER BY s.id DESC LIMIT 1
				""")
				.param("userId", userId)
				.param("gameType", gameType)
				.query((rs, n) -> new Seat(rs.getLong("session_id"), rs.getLong("session_player_id")))
				.optional();
	}

	/** 사용자 행을 잠근 상태에서 호출해야 같은 사용자의 세션이 중복 생성되지 않는다. */
	public Seat createSession(long userId, String gameType) {
		long sessionId = jdbc.sql("INSERT INTO game_sessions (game_type, status) VALUES (:gameType, 'OPEN') RETURNING id")
				.param("gameType", gameType)
				.query(Long.class)
				.single();
		long playerId = jdbc.sql("""
				INSERT INTO session_players (session_id, user_id, seat_no) VALUES (:sessionId, :userId, 1) RETURNING id
				""")
				.param("sessionId", sessionId)
				.param("userId", userId)
				.query(Long.class)
				.single();
		return new Seat(sessionId, playerId);
	}

	public void lockSession(long sessionId) {
		jdbc.sql("SELECT id FROM game_sessions WHERE id = :id FOR UPDATE").param("id", sessionId).query(Long.class).single();
	}

	public int lastRoundNo(long sessionId) {
		return jdbc.sql("SELECT COALESCE(MAX(round_no), 0) FROM game_rounds WHERE session_id = :id")
				.param("id", sessionId)
				.query(Integer.class)
				.single();
	}

	public long createRound(long sessionId, int roundNo, String rulesSnapshotJson) {
		return jdbc.sql("""
				INSERT INTO game_rounds (session_id, round_no, status, version, rules_snapshot)
				VALUES (:sessionId, :roundNo, 'IN_PROGRESS', 0, CAST(:rules AS jsonb))
				RETURNING id
				""")
				.param("sessionId", sessionId)
				.param("roundNo", roundNo)
				.param("rules", rulesSnapshotJson)
				.query(Long.class)
				.single();
	}

	/** 여러 요청에 걸친 판(블랙잭)은 행동마다 이 잠금 안에서 버전을 확인한다. 사용자 → 세션 → 라운드 순으로 잠근다. */
	public Optional<Round> lockRound(long roundId) {
		return round("SELECT id, session_id, round_no, status, version FROM game_rounds WHERE id = :id FOR UPDATE", roundId);
	}

	public Optional<Round> findRound(long roundId) {
		return round("SELECT id, session_id, round_no, status, version FROM game_rounds WHERE id = :id", roundId);
	}

	private Optional<Round> round(String sql, long roundId) {
		return jdbc.sql(sql)
				.param("id", roundId)
				.query((rs, n) -> new Round(rs.getLong("id"), rs.getLong("session_id"), rs.getInt("round_no"),
						rs.getString("status"), rs.getLong("version")))
				.optional();
	}

	public Optional<Long> latestRoundId(long sessionId) {
		return jdbc.sql("SELECT id FROM game_rounds WHERE session_id = :id ORDER BY round_no DESC LIMIT 1")
				.param("id", sessionId)
				.query(Long.class)
				.optional();
	}

	public Optional<Long> inProgressRoundId(long sessionId) {
		return jdbc.sql("SELECT id FROM game_rounds WHERE session_id = :id AND status = 'IN_PROGRESS'")
				.param("id", sessionId)
				.query(Long.class)
				.optional();
	}

	public void bumpVersion(long roundId) {
		jdbc.sql("UPDATE game_rounds SET version = version + 1 WHERE id = :id AND status = 'IN_PROGRESS'")
				.param("id", roundId)
				.update();
	}

	public void settleRound(long roundId) {
		jdbc.sql("""
				UPDATE game_rounds SET status = 'SETTLED', version = version + 1, settled_at = now()
				WHERE id = :id AND status = 'IN_PROGRESS'
				""")
				.param("id", roundId)
				.update();
	}

	/**
	 * 세븐 포커 방에 앉아 있는 동안에는 다른 게임을 시작할 수 없다. 포커 판의 칩은 앉은 사람의 잔액에서 바로 나가므로,
	 * 판 사이에 다른 게임을 시작해 두면 다음 판 도중 잔액이 엔진과 어긋날 수 있기 때문이다.
	 */
	public void requireNotSeatedInSevenPoker(long userId) {
		List<String> seated = pokerGamesSeatedAt(userId);
		if (seated.contains("SEVEN_POKER")) {
			throw ApiException.conflict("SEATED_IN_SEVEN_POKER", "세븐 포커 방에 앉아 있는 동안에는 다른 게임을 시작할 수 없습니다.");
		}
		if (seated.contains("HOLDEM")) {
			throw ApiException.conflict("SEATED_IN_HOLDEM", "홀덤 방에 앉아 있는 동안에는 다른 게임을 시작할 수 없습니다.");
		}
		if (seated.contains("HILO")) {
			throw ApiException.conflict("SEATED_IN_HILO", "하이로우 방에 앉아 있는 동안에는 다른 게임을 시작할 수 없습니다.");
		}
	}

	/**
	 * 사용자가 앉아 있는 포커 게임 종류. 예전에는 게임마다 한 번씩 세 번 조회했는데, 모든 1인 게임 베팅이 이것을 부르므로
	 * 한 번으로 줄였다(2026-11-12 백엔드 점검 2-9).
	 */
	private List<String> pokerGamesSeatedAt(long userId) {
		return jdbc.sql("""
				SELECT DISTINCT s.game_type
				FROM game_sessions s JOIN session_players sp ON sp.session_id = s.id
				WHERE sp.user_id = :userId AND sp.left_at IS NULL AND s.status = 'OPEN'
				  AND s.game_type IN ('SEVEN_POKER', 'HOLDEM', 'HILO')
				""")
				.param("userId", userId)
				.query(String.class)
				.list();
	}

	/** 세븐 포커·홀덤·하이로우 방에 앉아 있는지. 포커 칩은 잔액에서 바로 나가므로 잔액을 바꾸는 다른 기능이 이 값을 확인한다. */
	public boolean seatedAtPokerTable(long userId) {
		return !pokerGamesSeatedAt(userId).isEmpty();
	}

	/** 접수됐지만 정산되지 않은 베팅이 있으면 무료 충전을 막는다. */
	public boolean hasUnsettledBet(long userId) {
		return jdbc.sql("""
				SELECT EXISTS (
					SELECT 1 FROM bets b JOIN session_players sp ON sp.id = b.session_player_id
					WHERE sp.user_id = :userId AND b.status = 'ACCEPTED')
				""")
				.param("userId", userId)
				.query(Boolean.class)
				.single();
	}
}
