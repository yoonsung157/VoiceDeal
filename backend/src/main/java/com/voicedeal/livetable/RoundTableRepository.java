package com.voicedeal.livetable;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 테이블 한 줄(phase·round_id·phase_ends_at)과 판 표(started_at·끝난 시각)를 쓰는 공유 판(크래시·경주)의 공통 저장소.
 * 좌석·베팅 줄은 바카라·드래곤 타이거와 같은 bets·session_players이며, 그쪽은 {@link LiveTableRepository}를 쓴다.
 * 테이블·열 이름은 하위 클래스가 넘기는 상수뿐이다(사용자 입력 아님).
 *
 * @param <T> 테이블 상태
 * @param <B> 그 판의 베팅 한 줄(큰 금액부터 읽는다)
 */
public abstract class RoundTableRepository<T extends PhasedTable, B extends RoundTableRepository.Bet> {

	/** 베팅 한 줄에서 공통 코드가 쓰는 값. */
	public interface Bet {
		long id();

		long userId();

		long stake();

		String status();
	}

	/** 앞에서부터 limit명의 베팅과 그 판 전체 베팅 수. */
	public record Page<B>(List<B> bets, int count) {
	}

	protected final JdbcClient jdbc;
	private final String tableName;
	private final String roundsName;
	private final String endedColumn;
	private final String selectTable;
	private final String fromTable;
	private final String betColumns;
	private final RowMapper<T> tableMapper;
	private final RowMapper<B> betMapper;

	/**
	 * @param selectTable 테이블 상태 SELECT 목록(테이블은 t, 판은 r). open·due·server_now·remaining을 포함한다.
	 * @param betColumns 베팅 SELECT ... WHERE b.round_id = :roundId AND b.status <> 'REFUNDED'까지(sp가 session_players)
	 */
	protected RoundTableRepository(JdbcClient jdbc, String tableName, String roundsName, String endedColumn,
			String selectTable, String betColumns, RowMapper<T> tableMapper, RowMapper<B> betMapper) {
		this.jdbc = jdbc;
		this.tableName = tableName;
		this.roundsName = roundsName;
		this.endedColumn = endedColumn;
		this.selectTable = selectTable;
		this.fromTable = " FROM " + tableName + " t LEFT JOIN " + roundsName + " r ON r.round_id = t.round_id";
		this.betColumns = betColumns;
		this.tableMapper = tableMapper;
		this.betMapper = betMapper;
	}

	/** 테이블 상태 쿼리에 넣을 값(크래시는 배수 증가율). */
	protected JdbcClient.StatementSpec tableParams(JdbcClient.StatementSpec spec) {
		return spec;
	}

	public T find() {
		return table("");
	}

	/** 베팅·취소·멈춤이 잡는 공유 잠금. 단계를 바꾸는 쪽(FOR UPDATE)은 진행 중인 요청이 끝날 때까지 기다린다. */
	public T lockShared() {
		return table(" FOR SHARE OF t");
	}

	public T lock() {
		return table(" FOR UPDATE OF t");
	}

	private T table(String lock) {
		return tableParams(jdbc.sql(selectTable + fromTable + lock)).query(tableMapper).single();
	}

	/** 조회용: 테이블 상태·DB 시각·잔액을 한 번에 읽는다. */
	public PhasedTable.ViewState<T> viewState(long userId) {
		return tableParams(jdbc.sql(selectTable + ", (SELECT chip_balance FROM users WHERE id = :userId) AS balance" + fromTable))
				.param("userId", userId)
				.query((rs, n) -> new PhasedTable.ViewState<>(tableMapper.mapRow(rs, n), rs.getObject("balance", Long.class)))
				.single();
	}

	/** seconds가 null이면 끝 시각 없이(IDLE, 크래시 RUNNING) 둔다. */
	public void setPhase(String phase, Long roundId, Double seconds) {
		jdbc.sql("UPDATE " + tableName + """
				 SET phase = :phase, round_id = :roundId,
				       phase_ends_at = CASE WHEN CAST(:seconds AS double precision) IS NULL THEN NULL
				                            ELSE now() + make_interval(secs => CAST(:seconds AS double precision)) END
				""")
				.param("phase", phase)
				.param("roundId", roundId)
				.param("seconds", seconds)
				.update();
	}

	public void markStarted(long roundId) {
		jdbc.sql("UPDATE " + roundsName + " SET started_at = now() WHERE round_id = :roundId").param("roundId", roundId).update();
	}

	/** 터진(crashed_at)·도착한(finished_at) 시각을 남긴다. 기록(history)은 이 시각이 있는 판만 보인다. */
	public void markEnded(long roundId) {
		jdbc.sql("UPDATE " + roundsName + " SET " + endedColumn + " = now() WHERE round_id = :roundId")
				.param("roundId", roundId)
				.update();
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

	/** 판이 끝날 때 남은(멈추지 않았거나 1등이 아닌) 베팅을 한 번에 진 것으로 정산한다. */
	public int loseRest(long roundId) {
		return jdbc.sql("""
				UPDATE bets SET status = 'SETTLED', outcome = 'LOSE', payout_amount = 0, settled_at = now()
				WHERE round_id = :roundId AND status = 'ACCEPTED'
				""")
				.param("roundId", roundId)
				.update();
	}

	/** 취소하지 않은 그 판 베팅(큰 금액부터). userId가 있으면 그 사람 것만. */
	public List<B> bets(long roundId, Long userId) {
		return jdbc.sql(betColumns + """
				  AND (CAST(:userId AS bigint) IS NULL OR sp.user_id = :userId)
				ORDER BY b.stake_amount DESC, b.id
				""")
				.param("roundId", roundId)
				.param("userId", userId)
				.query(betMapper)
				.list();
	}

	/** 화면에 보일 앞의 limit명(큰 금액부터)과 전체 수. 전체를 읽어 자바에서 자르지 않는다. */
	public Page<B> topBets(long roundId, int limit) {
		int[] count = {0};
		List<B> bets = jdbc.sql(betColumns.replaceFirst("SELECT ", "SELECT count(*) OVER () AS total, ") + """
				ORDER BY b.stake_amount DESC, b.id LIMIT :limit
				""")
				.param("roundId", roundId)
				.param("limit", limit)
				.query((rs, n) -> {
					count[0] = rs.getInt("total");
					return betMapper.mapRow(rs, n);
				})
				.list();
		return new Page<>(bets, count[0]);
	}

	public Optional<Integer> roundNo(long roundId) {
		return jdbc.sql("SELECT round_no FROM game_rounds WHERE id = :id").param("id", roundId).query(Integer.class).optional();
	}

	/** 최근 끝난 판의 값(새것부터). */
	protected <V> List<V> history(String column, Class<V> type, long sessionId, int limit) {
		return jdbc.sql("SELECT r." + column + " FROM " + roundsName + " r JOIN game_rounds g ON g.id = r.round_id"
				+ " WHERE g.session_id = :sessionId AND r." + endedColumn + " IS NOT NULL ORDER BY r.round_id DESC LIMIT :limit")
				.param("sessionId", sessionId)
				.param("limit", limit)
				.query(type)
				.list();
	}
}
