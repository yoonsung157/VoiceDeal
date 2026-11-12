package com.voicedeal.raccoonrace;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 너구리 경주 테이블(raccoon_race_table·raccoon_race_rounds). 마감·도착 비교는 DB 시각(now())으로 한다.
 * 좌석·베팅 줄은 공유 테이블과 같은 bets·session_players를 쓰므로 {@link com.voicedeal.livetable.LiveTableRepository}를 함께 쓴다.
 */
@Repository
@Profile("!skeleton")
public class RaceRepository {

	/** open은 BETTING이면서 마감 전인지, due는 지금 단계의 끝 시각이 지났는지다. race는 판이 있을 때만 있다. */
	public record Table(long sessionId, String phase, Long roundId, OffsetDateTime phaseEndsAt, OffsetDateTime startedAt,
			RaceRules.Race race, boolean open, boolean due, OffsetDateTime serverNow, Double remaining) {
	}

	/** 조회 한 번에 읽는 테이블 상태와 그 사람 잔액(없는 사용자면 null). */
	public record ViewState(Table table, Long balance) {
	}

	/** 앞에서부터 limit명의 베팅과 그 판 전체 베팅 수. */
	public record Page(List<Bet> bets, int count) {
	}

	/** 경주 한 판의 베팅. lane은 1~3. */
	public record Bet(long id, long userId, String nickname, int lane, long stake, String status, String outcome, Long payout) {
	}

	private static final String SELECT_TABLE = """
			SELECT t.session_id, t.phase, t.round_id, t.phase_ends_at, r.started_at, r.winner, r.splits::text AS splits,
			       (t.phase = 'BETTING' AND t.phase_ends_at > now()) AS open,
			       (t.phase_ends_at IS NOT NULL AND t.phase_ends_at <= now()) AS due,
			       now() AS server_now, EXTRACT(EPOCH FROM (t.phase_ends_at - now()))::double precision AS remaining
			""";
	private static final String FROM_TABLE = " FROM raccoon_race_table t LEFT JOIN raccoon_race_rounds r ON r.round_id = t.round_id";
	private static final String TABLE_COLUMNS = SELECT_TABLE + FROM_TABLE;

	private final JdbcClient jdbc;

	public RaceRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Table find() {
		return table(TABLE_COLUMNS);
	}

	/** 베팅·취소가 잡는 공유 잠금. 단계를 바꾸는 쪽(FOR UPDATE)은 진행 중인 요청이 끝날 때까지 기다린다. */
	public Table lockShared() {
		return table(TABLE_COLUMNS + " FOR SHARE OF t");
	}

	public Table lock() {
		return table(TABLE_COLUMNS + " FOR UPDATE OF t");
	}

	/** 조회용: 테이블 상태·DB 시각·잔액을 한 번에 읽는다. */
	public ViewState viewState(long userId) {
		return jdbc.sql(SELECT_TABLE + ", (SELECT chip_balance FROM users WHERE id = :userId) AS balance" + FROM_TABLE)
				.param("userId", userId)
				.query((rs, n) -> new ViewState(table(rs), rs.getObject("balance", Long.class)))
				.single();
	}

	private Table table(String sql) {
		return jdbc.sql(sql)
				.query((rs, n) -> table(rs))
				.single();
	}

	private static Table table(ResultSet rs) throws SQLException {
		String splits = rs.getString("splits");
		RaceRules.Race race = splits == null ? null : new RaceRules.Race(rs.getInt("winner"), parseSplits(splits));
		return new Table(rs.getLong("session_id"), rs.getString("phase"), rs.getObject("round_id", Long.class),
				rs.getObject("phase_ends_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
				race, rs.getBoolean("open"), rs.getBoolean("due"), rs.getObject("server_now", OffsetDateTime.class),
				rs.getObject("remaining", Double.class));
	}

	/** "[[1,2],[3,4]]" 꼴(숫자 배열의 배열)만 읽는다. 서버가 쓴 값만 들어 있다. */
	static List<List<Integer>> parseSplits(String json) {
		List<List<Integer>> lanes = new ArrayList<>();
		String body = json.replace(" ", "");
		body = body.substring(2, body.length() - 2);
		for (String lane : body.split("\\],\\[")) {
			List<Integer> times = new ArrayList<>();
			for (String t : lane.split(",")) {
				times.add(Integer.parseInt(t));
			}
			lanes.add(List.copyOf(times));
		}
		return List.copyOf(lanes);
	}

	/** seconds가 null이면 끝 시각 없이(IDLE) 둔다. */
	public void setPhase(String phase, Long roundId, Double seconds) {
		jdbc.sql("""
				UPDATE raccoon_race_table SET phase = :phase, round_id = :roundId,
				       phase_ends_at = CASE WHEN CAST(:seconds AS double precision) IS NULL THEN NULL
				                            ELSE now() + make_interval(secs => CAST(:seconds AS double precision)) END
				""")
				.param("phase", phase)
				.param("roundId", roundId)
				.param("seconds", seconds)
				.update();
	}

	public void insertRound(long roundId, RaceRules.Race race) {
		jdbc.sql("INSERT INTO raccoon_race_rounds (round_id, winner, splits) VALUES (:roundId, :winner, CAST(:splits AS jsonb))")
				.param("roundId", roundId)
				.param("winner", race.winner())
				.param("splits", RaceRules.splitsJson(race))
				.update();
	}

	public void markStarted(long roundId) {
		jdbc.sql("UPDATE raccoon_race_rounds SET started_at = now() WHERE round_id = :roundId").param("roundId", roundId).update();
	}

	public void markFinished(long roundId) {
		jdbc.sql("UPDATE raccoon_race_rounds SET finished_at = now() WHERE round_id = :roundId").param("roundId", roundId).update();
	}

	/** 아직 정산 안 된 베팅만 정산한다. 정산했으면 true(같은 베팅을 두 번 지급하지 않게). */
	public boolean settle(long betId, String outcome, long payout) {
		return jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = :outcome, payout_amount = :payout, settled_at = now()
				WHERE id = :id AND status = 'ACCEPTED'
				""")
				.param("outcome", outcome)
				.param("payout", payout)
				.param("id", betId)
				.update() > 0;
	}

	private static final String BET_COLUMNS = """
			SELECT b.id, sp.user_id, u.nickname, b.target, b.stake_amount, b.status, b.outcome, b.payout_amount
			FROM bets b JOIN session_players sp ON sp.id = b.session_player_id JOIN users u ON u.id = sp.user_id
			WHERE b.round_id = :roundId AND b.status <> 'REFUNDED'
			""";

	/** 취소하지 않은 그 판 베팅(큰 금액부터). userId가 있으면 그 사람 것만. */
	public List<Bet> bets(long roundId, Long userId) {
		return jdbc.sql(BET_COLUMNS + """
				  AND (CAST(:userId AS bigint) IS NULL OR sp.user_id = :userId)
				ORDER BY b.stake_amount DESC, b.id
				""")
				.param("roundId", roundId)
				.param("userId", userId)
				.query((rs, n) -> bet(rs))
				.list();
	}

	/** 화면에 보일 앞의 limit명(큰 금액부터)과 전체 수. */
	public Page topBets(long roundId, int limit) {
		int[] count = {0};
		List<Bet> bets = jdbc.sql(BET_COLUMNS.replace("SELECT b.id,", "SELECT count(*) OVER () AS total, b.id,") + """
				ORDER BY b.stake_amount DESC, b.id LIMIT :limit
				""")
				.param("roundId", roundId)
				.param("limit", limit)
				.query((rs, n) -> {
					count[0] = rs.getInt("total");
					return bet(rs);
				})
				.list();
		return new Page(bets, count[0]);
	}

	private static Bet bet(ResultSet rs) throws SQLException {
		return new Bet(rs.getLong("id"), rs.getLong("user_id"), rs.getString("nickname"), RaceRules.lane(rs.getString("target")),
				rs.getLong("stake_amount"), rs.getString("status"), rs.getString("outcome"), rs.getObject("payout_amount", Long.class));
	}

	/** 1등에 건 사람을 정산한 뒤 남은 베팅을 한 번에 진 것으로 정산한다. */
	public int loseRest(long roundId) {
		return jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = 'LOSE', payout_amount = 0, settled_at = now()
				WHERE round_id = :roundId AND status = 'ACCEPTED'
				""")
				.param("roundId", roundId)
				.update();
	}

	public Optional<Integer> roundNo(long roundId) {
		return jdbc.sql("SELECT round_no FROM game_rounds WHERE id = :id").param("id", roundId).query(Integer.class).optional();
	}

	/** 최근 1등 너구리(새것부터). */
	public List<Integer> history(long sessionId, int limit) {
		return jdbc.sql("""
				SELECT r.winner FROM raccoon_race_rounds r JOIN game_rounds g ON g.id = r.round_id
				WHERE g.session_id = :sessionId AND r.finished_at IS NOT NULL
				ORDER BY r.round_id DESC LIMIT :limit
				""")
				.param("sessionId", sessionId)
				.param("limit", limit)
				.query(Integer.class)
				.list();
	}
}
