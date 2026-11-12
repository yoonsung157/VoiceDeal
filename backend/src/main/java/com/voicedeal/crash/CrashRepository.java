package com.voicedeal.crash;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.voicedeal.livetable.PhasedTable;
import com.voicedeal.livetable.RoundTableRepository;

/**
 * 크래시 테이블(crash_table·crash_rounds·crash_bets). 마감·터짐 비교는 DB 시각(now())으로 한다.
 * 단계·정산·참가자 읽기는 {@link RoundTableRepository}가 경주와 함께 맡는다.
 */
@Repository
@Profile("!skeleton")
public class CrashRepository extends RoundTableRepository<CrashRepository.Table, CrashRepository.Bet> {

	/**
	 * elapsed는 배수가 오르기 시작한 뒤 지난 초(오르기 전이면 null), open은 BETTING이면서 마감 전인지,
	 * due는 지금 단계가 끝났는지(RUNNING이면 터지는 시각이 지났는지), remaining은 끝날 때까지 남은 초다.
	 */
	public record Table(long sessionId, String phase, Long roundId, OffsetDateTime phaseEndsAt, OffsetDateTime startedAt,
			BigDecimal crashPoint, Double elapsed, boolean open, boolean due, OffsetDateTime serverNow, Double remaining)
			implements PhasedTable {
	}

	/** 크래시 한 판의 베팅. cashout은 멈춘 배수(아직이거나 졌으면 null)다. */
	public record Bet(long id, long userId, String nickname, String nameFrame, String nameColor, long stake, String status,
			String outcome, Long payout, BigDecimal cashout) implements RoundTableRepository.Bet {
	}

	/** RUNNING의 끝은 터지는 시각(started_at + ln(배수)/증가율)이다. */
	private static final String CRASH_AT =
			"r.started_at + make_interval(secs => CAST(ln(r.crash_point) / :growth AS double precision))";
	private static final String SELECT_TABLE = """
			SELECT t.session_id, t.phase, t.round_id, t.phase_ends_at, r.started_at, r.crash_point,
			       EXTRACT(EPOCH FROM (now() - r.started_at))::double precision AS elapsed,
			       (t.phase = 'BETTING' AND t.phase_ends_at > now()) AS open,
			       CASE WHEN t.phase = 'RUNNING' THEN %1$s <= now()
			            ELSE t.phase_ends_at IS NOT NULL AND t.phase_ends_at <= now() END AS due,
			       now() AS server_now,
			       EXTRACT(EPOCH FROM (CASE WHEN t.phase = 'RUNNING' THEN %1$s ELSE t.phase_ends_at END - now()))::double precision
			           AS remaining
			""".formatted(CRASH_AT);
	private static final String BET_COLUMNS = """
			SELECT b.id, sp.user_id, u.nickname, u.name_frame, u.name_color, b.stake_amount, b.status, b.outcome, b.payout_amount,
			       c.cashout
			FROM bets b JOIN session_players sp ON sp.id = b.session_player_id JOIN users u ON u.id = sp.user_id
			JOIN crash_bets c ON c.bet_id = b.id
			WHERE b.round_id = :roundId AND b.status <> 'REFUNDED'
			""";

	public CrashRepository(JdbcClient jdbc) {
		super(jdbc, "crash_table", "crash_rounds", "crashed_at", SELECT_TABLE, BET_COLUMNS, (rs, n) -> table(rs),
				(rs, n) -> bet(rs));
	}

	@Override
	protected JdbcClient.StatementSpec tableParams(JdbcClient.StatementSpec spec) {
		return spec.param("growth", CrashRules.GROWTH);
	}

	private static Table table(ResultSet rs) throws SQLException {
		return new Table(rs.getLong("session_id"), rs.getString("phase"), rs.getObject("round_id", Long.class),
				rs.getObject("phase_ends_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
				rs.getBigDecimal("crash_point"), rs.getObject("elapsed", Double.class), rs.getBoolean("open"),
				rs.getBoolean("due"), rs.getObject("server_now", OffsetDateTime.class), rs.getObject("remaining", Double.class));
	}

	private static Bet bet(ResultSet rs) throws SQLException {
		return new Bet(rs.getLong("id"), rs.getLong("user_id"), rs.getString("nickname"), rs.getString("name_frame"),
				rs.getString("name_color"), rs.getLong("stake_amount"), rs.getString("status"), rs.getString("outcome"),
				rs.getObject("payout_amount", Long.class), rs.getBigDecimal("cashout"));
	}

	public void insertRound(long roundId, BigDecimal crashPoint) {
		jdbc.sql("INSERT INTO crash_rounds (round_id, crash_point) VALUES (:roundId, :point)")
				.param("roundId", roundId)
				.param("point", crashPoint)
				.update();
	}

	/** 자동 멈춤은 없애서(2026-11-03) crash_bets.auto_cashout은 늘 NULL이다. */
	public void insertCrashBet(long betId) {
		jdbc.sql("INSERT INTO crash_bets (bet_id) VALUES (:betId)").param("betId", betId).update();
	}

	/** 아직 정산 안 된 베팅만 정산하고 멈춘 배수를 남긴다. 정산했으면 true(같은 베팅을 두 번 지급하지 않게). */
	public boolean settle(long betId, String outcome, long payout, BigDecimal cashout) {
		if (!settle(betId, outcome, payout)) {
			return false;
		}
		jdbc.sql("UPDATE crash_bets SET cashout = :cashout WHERE bet_id = :id").param("cashout", cashout).param("id", betId).update();
		return true;
	}

	/** 최근 터진 배수(새것부터). */
	public List<BigDecimal> history(long sessionId, int limit) {
		return history("crash_point", BigDecimal.class, sessionId, limit);
	}
}
