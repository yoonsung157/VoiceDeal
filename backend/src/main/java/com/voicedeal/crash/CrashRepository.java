package com.voicedeal.crash;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 크래시 테이블(crash_table·crash_rounds·crash_bets). 마감·터짐 비교는 DB 시각(now())으로 한다.
 * 좌석·베팅 줄은 공유 테이블과 같은 bets·session_players를 쓰므로 {@link com.voicedeal.livetable.LiveTableRepository}를 함께 쓴다.
 */
@Repository
@Profile("!skeleton")
public class CrashRepository {

	/**
	 * elapsed는 배수가 오르기 시작한 뒤 지난 초(오르기 전이면 null), open은 BETTING이면서 마감 전인지,
	 * due는 지금 단계가 끝났는지(RUNNING이면 터지는 시각이 지났는지)다.
	 */
	public record Table(long sessionId, String phase, Long roundId, OffsetDateTime phaseEndsAt, OffsetDateTime startedAt,
			BigDecimal crashPoint, Double elapsed, boolean open, boolean due) {
	}

	/** 크래시 한 판의 베팅. cashout은 멈춘 배수(아직이거나 졌으면 null)다. */
	public record Bet(long id, long userId, String nickname, long stake, String status, String outcome, Long payout,
			BigDecimal autoCashout, BigDecimal cashout) {
	}

	private static final String TABLE_COLUMNS = """
			SELECT t.session_id, t.phase, t.round_id, t.phase_ends_at, r.started_at, r.crash_point,
			       EXTRACT(EPOCH FROM (now() - r.started_at))::double precision AS elapsed,
			       (t.phase = 'BETTING' AND t.phase_ends_at > now()) AS open,
			       CASE WHEN t.phase = 'RUNNING'
			            THEN r.started_at + make_interval(secs => CAST(ln(r.crash_point) / :growth AS double precision)) <= now()
			            ELSE t.phase_ends_at IS NOT NULL AND t.phase_ends_at <= now() END AS due
			FROM crash_table t LEFT JOIN crash_rounds r ON r.round_id = t.round_id
			""";

	private final JdbcClient jdbc;

	public CrashRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Table find() {
		return table(TABLE_COLUMNS);
	}

	/** 베팅·취소·멈춤이 잡는 공유 잠금. 단계를 바꾸는 쪽(FOR UPDATE)은 진행 중인 요청이 끝날 때까지 기다린다. */
	public Table lockShared() {
		return table(TABLE_COLUMNS + " FOR SHARE OF t");
	}

	public Table lock() {
		return table(TABLE_COLUMNS + " FOR UPDATE OF t");
	}

	private Table table(String sql) {
		return jdbc.sql(sql)
				.param("growth", CrashRules.GROWTH)
				.query((rs, n) -> new Table(rs.getLong("session_id"), rs.getString("phase"), rs.getObject("round_id", Long.class),
						rs.getObject("phase_ends_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
						rs.getBigDecimal("crash_point"), rs.getObject("elapsed", Double.class), rs.getBoolean("open"),
						rs.getBoolean("due")))
				.single();
	}

	/** seconds가 null이면 끝 시각 없이(IDLE·RUNNING) 둔다. */
	public void setPhase(String phase, Long roundId, Double seconds) {
		jdbc.sql("""
				UPDATE crash_table SET phase = :phase, round_id = :roundId,
				       phase_ends_at = CASE WHEN CAST(:seconds AS double precision) IS NULL THEN NULL
				                            ELSE now() + make_interval(secs => CAST(:seconds AS double precision)) END
				""")
				.param("phase", phase)
				.param("roundId", roundId)
				.param("seconds", seconds)
				.update();
	}

	public void insertRound(long roundId, BigDecimal crashPoint) {
		jdbc.sql("INSERT INTO crash_rounds (round_id, crash_point) VALUES (:roundId, :point)")
				.param("roundId", roundId)
				.param("point", crashPoint)
				.update();
	}

	public void markStarted(long roundId) {
		jdbc.sql("UPDATE crash_rounds SET started_at = now() WHERE round_id = :roundId").param("roundId", roundId).update();
	}

	public void markCrashed(long roundId) {
		jdbc.sql("UPDATE crash_rounds SET crashed_at = now() WHERE round_id = :roundId").param("roundId", roundId).update();
	}

	public void insertCrashBet(long betId, BigDecimal autoCashout) {
		jdbc.sql("INSERT INTO crash_bets (bet_id, auto_cashout) VALUES (:betId, :auto)")
				.param("betId", betId)
				.param("auto", autoCashout)
				.update();
	}

	/** 아직 정산 안 된 베팅만 정산한다. 정산했으면 true(같은 베팅을 두 번 지급하지 않게). */
	public boolean settle(long betId, String outcome, long payout, BigDecimal cashout) {
		int changed = jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = :outcome, payout_amount = :payout, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("outcome", outcome)
				.param("payout", payout)
				.param("id", betId)
				.update();
		if (changed == 0) {
			return false;
		}
		if (cashout != null) {
			jdbc.sql("UPDATE crash_bets SET cashout = :cashout WHERE bet_id = :id").param("cashout", cashout).param("id", betId).update();
		}
		return true;
	}

	/** 취소하지 않은 그 판 베팅(큰 금액부터). userId가 있으면 그 사람 것만. */
	public List<Bet> bets(long roundId, Long userId) {
		return jdbc.sql("""
				SELECT b.id, sp.user_id, u.nickname, b.stake_amount, b.status, b.outcome, b.payout_amount,
				       c.auto_cashout, c.cashout
				FROM bets b JOIN session_players sp ON sp.id = b.session_player_id JOIN users u ON u.id = sp.user_id
				JOIN crash_bets c ON c.bet_id = b.id
				WHERE b.round_id = :roundId AND b.status <> 'REFUNDED'
				  AND (CAST(:userId AS bigint) IS NULL OR sp.user_id = :userId)
				ORDER BY b.stake_amount DESC, b.id
				""")
				.param("roundId", roundId)
				.param("userId", userId)
				.query((rs, n) -> new Bet(rs.getLong("id"), rs.getLong("user_id"), rs.getString("nickname"),
						rs.getLong("stake_amount"), rs.getString("status"), rs.getString("outcome"),
						rs.getObject("payout_amount", Long.class), rs.getBigDecimal("auto_cashout"), rs.getBigDecimal("cashout")))
				.list();
	}

	/** 자동 멈춤 배수에 닿았지만 아직 멈추지 않은 사람들(잠그는 순서를 맞추려고 오름차순). */
	public List<Long> autoCashoutUserIds(long roundId, BigDecimal multiplier) {
		return jdbc.sql("""
				SELECT DISTINCT sp.user_id FROM bets b JOIN session_players sp ON sp.id = b.session_player_id
				JOIN crash_bets c ON c.bet_id = b.id
				WHERE b.round_id = :roundId AND b.status = 'ACCEPTED' AND c.auto_cashout <= :multiplier
				ORDER BY sp.user_id
				""")
				.param("roundId", roundId)
				.param("multiplier", multiplier)
				.query(Long.class)
				.list();
	}

	public Optional<Integer> roundNo(long roundId) {
		return jdbc.sql("SELECT round_no FROM game_rounds WHERE id = :id").param("id", roundId).query(Integer.class).optional();
	}

	/** 최근 터진 배수(새것부터). */
	public List<BigDecimal> history(long sessionId, int limit) {
		return jdbc.sql("""
				SELECT c.crash_point FROM crash_rounds c JOIN game_rounds g ON g.id = c.round_id
				WHERE g.session_id = :sessionId AND c.crashed_at IS NOT NULL
				ORDER BY c.round_id DESC LIMIT :limit
				""")
				.param("sessionId", sessionId)
				.param("limit", limit)
				.query(BigDecimal.class)
				.list();
	}
}
