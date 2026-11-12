package com.voicedeal.livetable;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 공유 테이블(live_tables·live_table_rounds)과 그 판의 베팅. 마감 비교는 DB 시각(now())으로 한다. */
@Repository
@Profile("!skeleton")
public class LiveTableRepository {

	/**
	 * open은 BETTING이면서 마감 전인지(DB 시각 기준), due는 지금 단계의 끝 시각이 지났는지다.
	 * serverNow는 읽은 순간의 DB 시각, remaining은 끝 시각까지 남은 초(끝 시각이 없으면 null)다.
	 */
	public record Table(String gameType, long sessionId, String phase, Long roundId, OffsetDateTime phaseEndsAt,
			int shoeNo, int shoePos, boolean open, boolean due, OffsetDateTime serverNow, Double remaining)
			implements PhasedTable {

		/** 슈 크기는 새 슈(shoe_no)마다 바뀌므로 열쇠에 넣는다. */
		@Override
		public List<Object> viewKey() {
			return List.of(sessionId, String.valueOf(roundId), phase, shoeNo);
		}
	}

	public record Bet(long id, long userId, long sessionPlayerId, String target, long stake, String status,
			String outcome, Long payout) {
	}

	public record Total(String target, long amount, int players) {
	}

	public record RoundInfo(int roundNo, int shoeNo, OffsetDateTime settledAt, boolean firstOfShoe) {
	}

	private static final String SELECT_TABLE = """
			SELECT game_type, session_id, phase, round_id, phase_ends_at, shoe_no, shoe_pos,
			       (phase = 'BETTING' AND phase_ends_at > now()) AS open,
			       (phase_ends_at IS NOT NULL AND phase_ends_at <= now()) AS due,
			       now() AS server_now, EXTRACT(EPOCH FROM (phase_ends_at - now()))::double precision AS remaining
			""";
	private static final String FROM_TABLE = " FROM live_tables WHERE game_type = :gameType";
	private static final String TABLE_COLUMNS = SELECT_TABLE + FROM_TABLE;

	private final JdbcClient jdbc;

	public LiveTableRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<Table> find(String gameType) {
		return table(TABLE_COLUMNS, gameType);
	}

	/** 베팅·취소가 잡는 공유 잠금. 마감(FOR UPDATE)은 진행 중인 베팅이 끝날 때까지 기다린다. */
	public Table lockShared(String gameType) {
		return table(TABLE_COLUMNS + " FOR SHARE", gameType).orElseThrow();
	}

	public Table lock(String gameType) {
		return table(TABLE_COLUMNS + " FOR UPDATE", gameType).orElseThrow();
	}

	/** 조회용: 테이블 상태·DB 시각·잔액을 한 번에 읽는다. */
	public Optional<PhasedTable.ViewState<Table>> viewState(String gameType, long userId) {
		return jdbc.sql(SELECT_TABLE + ", (SELECT chip_balance FROM users WHERE id = :userId) AS balance" + FROM_TABLE)
				.param("gameType", gameType)
				.param("userId", userId)
				.query((rs, n) -> new PhasedTable.ViewState<>(table(rs), rs.getObject("balance", Long.class)))
				.optional();
	}

	private Optional<Table> table(String sql, String gameType) {
		return jdbc.sql(sql)
				.param("gameType", gameType)
				.query((rs, n) -> table(rs))
				.optional();
	}

	private static Table table(ResultSet rs) throws SQLException {
		return new Table(rs.getString("game_type"), rs.getLong("session_id"), rs.getString("phase"),
				rs.getObject("round_id", Long.class), rs.getObject("phase_ends_at", OffsetDateTime.class),
				rs.getInt("shoe_no"), rs.getInt("shoe_pos"), rs.getBoolean("open"), rs.getBoolean("due"),
				rs.getObject("server_now", OffsetDateTime.class), rs.getObject("remaining", Double.class));
	}

	/** seconds가 null이면 끝 시각 없이(IDLE·CLOSING) 둔다. */
	public void setPhase(String gameType, String phase, Long roundId, Double seconds) {
		jdbc.sql("""
				UPDATE live_tables SET phase = :phase, round_id = :roundId,
				       phase_ends_at = CASE WHEN CAST(:seconds AS double precision) IS NULL THEN NULL
				                            ELSE now() + make_interval(secs => CAST(:seconds AS double precision)) END
				WHERE game_type = :gameType
				""")
				.param("phase", phase)
				.param("roundId", roundId)
				.param("seconds", seconds)
				.param("gameType", gameType)
				.update();
	}

	public String shoe(String gameType) {
		return jdbc.sql("SELECT shoe::text FROM live_tables WHERE game_type = :gameType")
				.param("gameType", gameType)
				.query(String.class)
				.single();
	}

	public int shoeSize(String gameType) {
		return jdbc.sql("SELECT jsonb_array_length(shoe) FROM live_tables WHERE game_type = :gameType")
				.param("gameType", gameType)
				.query(Integer.class)
				.single();
	}

	public void newShoe(String gameType, String shoeJson) {
		jdbc.sql("""
				UPDATE live_tables SET shoe = CAST(:shoe AS jsonb), shoe_no = shoe_no + 1, shoe_pos = 0
				WHERE game_type = :gameType
				""")
				.param("shoe", shoeJson)
				.param("gameType", gameType)
				.update();
	}

	public void setShoePos(String gameType, int pos) {
		jdbc.sql("UPDATE live_tables SET shoe_pos = :pos WHERE game_type = :gameType")
				.param("pos", pos)
				.param("gameType", gameType)
				.update();
	}

	public void insertRound(long roundId, String gameType, int shoeNo, double bettingSeconds) {
		jdbc.sql("""
				INSERT INTO live_table_rounds (round_id, game_type, shoe_no, betting_ends_at)
				VALUES (:roundId, :gameType, :shoeNo, now() + make_interval(secs => :seconds))
				""")
				.param("roundId", roundId)
				.param("gameType", gameType)
				.param("shoeNo", shoeNo)
				.param("seconds", bettingSeconds)
				.update();
	}

	public Optional<RoundInfo> roundInfo(long roundId) {
		return jdbc.sql("""
				SELECT g.round_no, l.shoe_no, g.settled_at,
				       NOT EXISTS (SELECT 1 FROM live_table_rounds p
				                   WHERE p.game_type = l.game_type AND p.shoe_no = l.shoe_no AND p.round_id < l.round_id) AS first_of_shoe
				FROM game_rounds g JOIN live_table_rounds l ON l.round_id = g.id
				WHERE g.id = :roundId
				""")
				.param("roundId", roundId)
				.query((rs, n) -> new RoundInfo(rs.getInt("round_no"), rs.getInt("shoe_no"),
						rs.getObject("settled_at", OffsetDateTime.class), rs.getBoolean("first_of_shoe")))
				.optional();
	}

	public Optional<Long> seat(long sessionId, long userId) {
		return jdbc.sql("SELECT id FROM session_players WHERE session_id = :sessionId AND user_id = :userId AND left_at IS NULL")
				.param("sessionId", sessionId)
				.param("userId", userId)
				.query(Long.class)
				.optional();
	}

	/** 처음 거는 사람의 자리. 자리 번호가 겹치지 않게 테이블마다 트랜잭션 잠금(advisory)으로 한 명씩 만든다. */
	public long addSeat(long sessionId, long userId) {
		jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", sessionId).query(Object.class).single();
		return seat(sessionId, userId).orElseGet(() -> jdbc.sql("""
				INSERT INTO session_players (session_id, user_id, seat_no)
				SELECT :sessionId, :userId, COALESCE(MAX(seat_no), 0) + 1 FROM session_players WHERE session_id = :sessionId
				RETURNING id
				""")
				.param("sessionId", sessionId)
				.param("userId", userId)
				.query(Long.class)
				.single());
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

	/** 마감 전 취소. 원금을 그대로 돌려주는 REFUNDED로 남긴다. */
	public void refundBet(long betId) {
		jdbc.sql("""
				UPDATE bets SET status = 'REFUNDED', outcome = 'VOID', payout_amount = stake_amount, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("id", betId)
				.update();
	}

	/** 취소하지 않은 베팅. sessionPlayerId가 null이면 그 판 전체다. */
	public List<Bet> bets(long roundId, Long sessionPlayerId) {
		return jdbc.sql("""
				SELECT b.id, sp.user_id, b.session_player_id, b.target, b.stake_amount, b.status, b.outcome, b.payout_amount
				FROM bets b JOIN session_players sp ON sp.id = b.session_player_id
				WHERE b.round_id = :roundId AND b.status <> 'REFUNDED'
				  AND (CAST(:sessionPlayerId AS bigint) IS NULL OR b.session_player_id = :sessionPlayerId)
				ORDER BY b.id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.query((rs, n) -> bet(rs))
				.list();
	}

	/** 그 사람이 이번 판에 건 것(취소한 것 빼고). 조회용으로 자리 찾기와 베팅 읽기를 한 번에 한다. */
	public List<Bet> betsOf(long roundId, long sessionId, long userId) {
		return jdbc.sql("""
				SELECT b.id, sp.user_id, b.session_player_id, b.target, b.stake_amount, b.status, b.outcome, b.payout_amount
				FROM bets b JOIN session_players sp ON sp.id = b.session_player_id
				WHERE b.round_id = :roundId AND b.status <> 'REFUNDED'
				  AND sp.session_id = :sessionId AND sp.user_id = :userId AND sp.left_at IS NULL
				ORDER BY b.id
				""")
				.param("roundId", roundId)
				.param("sessionId", sessionId)
				.param("userId", userId)
				.query((rs, n) -> bet(rs))
				.list();
	}

	private static Bet bet(ResultSet rs) throws SQLException {
		return new Bet(rs.getLong("id"), rs.getLong("user_id"), rs.getLong("session_player_id"), rs.getString("target"),
				rs.getLong("stake_amount"), rs.getString("status"), rs.getString("outcome"), rs.getObject("payout_amount", Long.class));
	}

	/** 마감 뒤 정산할 사람들(잠그는 순서를 맞추려고 오름차순). */
	public List<Long> bettorIds(long roundId) {
		return jdbc.sql("""
				SELECT DISTINCT sp.user_id FROM bets b JOIN session_players sp ON sp.id = b.session_player_id
				WHERE b.round_id = :roundId AND b.status = 'ACCEPTED' ORDER BY sp.user_id
				""")
				.param("roundId", roundId)
				.query(Long.class)
				.list();
	}

	public List<Total> totals(long roundId) {
		return jdbc.sql("""
				SELECT target, SUM(stake_amount) AS amount, COUNT(DISTINCT session_player_id) AS players
				FROM bets WHERE round_id = :roundId AND status <> 'REFUNDED'
				GROUP BY target ORDER BY target
				""")
				.param("roundId", roundId)
				.query((rs, n) -> new Total(rs.getString("target"), rs.getLong("amount"), rs.getInt("players")))
				.list();
	}
}
