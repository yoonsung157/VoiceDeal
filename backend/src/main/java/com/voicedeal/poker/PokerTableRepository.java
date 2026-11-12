package com.voicedeal.poker;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 세 포커 게임(세븐 포커·홀덤·하이로우)이 같이 쓰는 방(game_sessions + {prefix}_rooms), 좌석({prefix}_seats),
 * 판 상태({prefix}_rounds), 베팅, 팟({prefix}_pots) 저장소. 세 게임은 표 이름과 게임 종류만 다르다(백엔드 점검 3-1).
 * 게임마다 다른 것(홀덤 버튼, 팟을 받은 사람 기록)은 게임별 저장소가 더한다.
 * 표 이름·게임 종류는 코드에 박힌 상수라 SQL에 그대로 넣는다(부분 인덱스가 게임 종류 글자를 보고 쓰이게).
 */
public abstract class PokerTableRepository {

	/** buttonSeatNo는 홀덤만 쓴다(다른 게임은 늘 null). */
	public record Room(long id, String name, long hostUserId, Instant nextHandAt, Integer buttonSeatNo) {

		public Room withHost(long userId) {
			return new Room(id, name, userId, nextHandAt, buttonSeatNo);
		}
	}

	public record RoomSummary(long id, String name, int players, boolean inHand) {
	}

	public record SeatRow(long sessionPlayerId, long userId, int seatNo, String nickname, boolean away,
			boolean leaveAfterHand, String avatar, String nameFrame, String nameColor) {
	}

	public record Bet(long id, long stake) {
	}

	/** 판 상태 JSON과 마감 시각(없으면 null). */
	public record RoundState(String state, Instant deadline) {
	}

	/** 방의 가장 최근 판과 그 상태. */
	public record LatestRound(long id, int roundNo, String status, long version, RoundState state) {
	}

	protected final JdbcClient jdbc;
	private final String gameType;
	private final String prefix;
	private final String buttonColumn;

	/**
	 * gameType은 game_sessions.game_type이자 bets.target, prefix는 게임 표 이름 앞부분(seven_poker·holdem·hilo)이다.
	 * button이면 방 표의 button_seat_no를 읽는다.
	 */
	protected PokerTableRepository(JdbcClient jdbc, String gameType, String prefix, boolean button) {
		this.jdbc = jdbc;
		this.gameType = gameType;
		this.prefix = prefix;
		this.buttonColumn = button ? "r.button_seat_no" : "NULL::integer AS button_seat_no";
	}

	/** SQL의 {@code ${p}}를 표 이름 앞부분으로, {@code ${game}}을 게임 종류로 바꾼다. */
	protected String sql(String text) {
		return text.replace("${p}", prefix).replace("${game}", gameType).replace("${button}", buttonColumn);
	}

	// --- 방 ---

	public long createRoom(String name, long hostUserId) {
		long sessionId = jdbc.sql(sql("INSERT INTO game_sessions (game_type, status) VALUES ('${game}', 'OPEN') RETURNING id"))
				.query(Long.class)
				.single();
		jdbc.sql(sql("INSERT INTO ${p}_rooms (session_id, name, host_user_id) VALUES (:id, :name, :host)"))
				.param("id", sessionId)
				.param("name", name)
				.param("host", hostUserId)
				.update();
		return sessionId;
	}

	/** 잠금 순서의 첫 단계. 같은 방의 요청·시간 처리는 이 행 잠금으로 직렬화된다. 닫힌 방은 찾지 않는다. */
	public Optional<Room> lockRoom(long roomId) {
		return room("""
				SELECT s.id, r.name, r.host_user_id, r.next_hand_at, ${button}
				FROM game_sessions s JOIN ${p}_rooms r ON r.session_id = s.id
				WHERE s.id = :id AND s.status = 'OPEN'
				FOR UPDATE OF s, r
				""", roomId);
	}

	public Optional<Room> findRoom(long roomId) {
		return room("""
				SELECT s.id, r.name, r.host_user_id, r.next_hand_at, ${button}
				FROM game_sessions s JOIN ${p}_rooms r ON r.session_id = s.id
				WHERE s.id = :id AND s.status = 'OPEN'
				""", roomId);
	}

	private Optional<Room> room(String text, long roomId) {
		return jdbc.sql(sql(text))
				.param("id", roomId)
				.query((rs, n) -> new Room(rs.getLong("id"), rs.getString("name"), rs.getLong("host_user_id"),
						instant(rs.getObject("next_hand_at", OffsetDateTime.class)),
						(Integer) rs.getObject("button_seat_no")))
				.optional();
	}

	public List<RoomSummary> openRooms() {
		return jdbc.sql(sql("""
				SELECT s.id, r.name,
					(SELECT count(*) FROM session_players sp WHERE sp.session_id = s.id AND sp.left_at IS NULL) AS players,
					EXISTS (SELECT 1 FROM game_rounds g WHERE g.session_id = s.id AND g.status = 'IN_PROGRESS') AS in_hand
				FROM game_sessions s JOIN ${p}_rooms r ON r.session_id = s.id
				WHERE s.status = 'OPEN'
				ORDER BY s.id
				"""))
				.query((rs, n) -> new RoomSummary(rs.getLong("id"), rs.getString("name"), rs.getInt("players"),
						rs.getBoolean("in_hand")))
				.list();
	}

	public void setHost(long roomId, long userId) {
		jdbc.sql(sql("UPDATE ${p}_rooms SET host_user_id = :host WHERE session_id = :id"))
				.param("host", userId)
				.param("id", roomId)
				.update();
	}

	public void closeRoom(long roomId) {
		jdbc.sql("UPDATE game_sessions SET status = 'CLOSED', closed_at = now() WHERE id = :id AND status = 'OPEN'")
				.param("id", roomId)
				.update();
		scheduleNextHand(roomId, null);
	}

	/** seconds가 null이면 예약을 지운다. 판 시작·끝·자리 변화 때 불리므로 마지막 활동 시각도 함께 새로 한다. */
	public void scheduleNextHand(long roomId, Integer seconds) {
		jdbc.sql(sql("""
				UPDATE ${p}_rooms
				SET next_hand_at = CASE WHEN CAST(:secs AS integer) IS NULL THEN NULL
					ELSE now() + make_interval(secs => CAST(:secs AS integer)) END,
					last_activity_at = now()
				WHERE session_id = :id
				"""))
				.param("secs", seconds, Types.INTEGER)
				.param("id", roomId)
				.update();
	}

	public boolean isNextHandDue(long roomId) {
		return jdbc.sql(sql("SELECT EXISTS (SELECT 1 FROM ${p}_rooms WHERE session_id = :id AND next_hand_at <= now())"))
				.param("id", roomId)
				.query(Boolean.class)
				.single();
	}

	public List<Long> dueRooms() {
		return jdbc.sql(sql("""
				SELECT r.session_id FROM ${p}_rooms r JOIN game_sessions s ON s.id = r.session_id
				WHERE r.next_hand_at <= now() AND s.status = 'OPEN'
				ORDER BY r.next_hand_at
				"""))
				.query(Long.class)
				.list();
	}

	/**
	 * 앉은 사람이 방을 보거나 들어오면 활동으로 센다. 알림마다 앉은 사람 모두가 조회하므로 1분 안에 고친 적이 있으면 건너뛴다
	 * (빈 방 정리 기준은 30분이라 1분 늦어도 상관없다).
	 */
	public void touch(long roomId) {
		jdbc.sql(sql("""
				UPDATE ${p}_rooms SET last_activity_at = now()
				WHERE session_id = :id AND last_activity_at < now() - interval '1 minute'
				""")).param("id", roomId).update();
	}

	private static final String IDLE = """
			s.status = 'OPEN' AND r.next_hand_at IS NULL
			AND r.last_activity_at < now() - make_interval(mins => :mins)
			AND NOT EXISTS (SELECT 1 FROM game_rounds g WHERE g.session_id = s.id AND g.status = 'IN_PROGRESS')
			""";

	/** 진행 중인 판도 예약된 판도 없이 minutes분 넘게 활동이 없는 방. */
	public List<Long> idleRooms(int minutes) {
		return jdbc.sql(sql("SELECT s.id FROM ${p}_rooms r JOIN game_sessions s ON s.id = r.session_id WHERE " + IDLE))
				.param("mins", minutes)
				.query(Long.class)
				.list();
	}

	/** 방 잠금을 잡은 뒤 다시 확인한다(그 사이 누가 들어왔거나 판이 시작됐을 수 있다). */
	public boolean isIdle(long roomId, int minutes) {
		return jdbc.sql(sql("SELECT EXISTS (SELECT 1 FROM ${p}_rooms r JOIN game_sessions s ON s.id = r.session_id WHERE s.id = :id AND "
				+ IDLE + ")"))
				.param("id", roomId)
				.param("mins", minutes)
				.query(Boolean.class)
				.single();
	}

	// --- 좌석 ---

	/** 지금 앉아 있는 좌석(좌석 번호 순). */
	public List<SeatRow> seats(long roomId) {
		return jdbc.sql(sql("""
				SELECT sp.id, sp.user_id, sp.seat_no, u.nickname, ps.away_since IS NOT NULL AS away, ps.leave_after_hand, u.avatar, u.name_frame, u.name_color
				FROM session_players sp
				JOIN ${p}_seats ps ON ps.session_player_id = sp.id
				JOIN users u ON u.id = sp.user_id
				WHERE sp.session_id = :id AND sp.left_at IS NULL
				ORDER BY sp.seat_no
				"""))
				.param("id", roomId)
				.query((rs, n) -> new SeatRow(rs.getLong("id"), rs.getLong("user_id"), rs.getInt("seat_no"),
						rs.getString("nickname"), rs.getBoolean("away"), rs.getBoolean("leave_after_hand"), rs.getString("avatar"), rs.getString("name_frame"), rs.getString("name_color")))
				.list();
	}

	/** 사용자가 앉아 있는 이 게임의 방. 한 번에 한 방에만 앉을 수 있다. */
	public Optional<Long> seatedRoomId(long userId) {
		return jdbc.sql(sql("""
				SELECT s.id FROM game_sessions s JOIN session_players sp ON sp.session_id = s.id
				WHERE sp.user_id = :userId AND sp.left_at IS NULL AND s.status = 'OPEN' AND s.game_type = '${game}'
				"""))
				.param("userId", userId)
				.query(Long.class)
				.optional();
	}

	public long addSeat(long roomId, long userId, int seatNo) {
		long playerId = jdbc.sql("""
				INSERT INTO session_players (session_id, user_id, seat_no) VALUES (:roomId, :userId, :seatNo) RETURNING id
				""")
				.param("roomId", roomId)
				.param("userId", userId)
				.param("seatNo", seatNo)
				.query(Long.class)
				.single();
		jdbc.sql(sql("INSERT INTO ${p}_seats (session_player_id) VALUES (:id)")).param("id", playerId).update();
		touch(roomId);
		return playerId;
	}

	public void leaveSeat(long sessionPlayerId) {
		jdbc.sql("UPDATE session_players SET left_at = now() WHERE id = :id AND left_at IS NULL")
				.param("id", sessionPlayerId)
				.update();
	}

	public void markLeaveAfterHand(long sessionPlayerId) {
		jdbc.sql(sql("UPDATE ${p}_seats SET leave_after_hand = true WHERE session_player_id = :id"))
				.param("id", sessionPlayerId)
				.update();
	}

	public void setAway(long sessionPlayerId, boolean away) {
		jdbc.sql(sql("""
				UPDATE ${p}_seats SET away_since = CASE WHEN :away THEN COALESCE(away_since, now()) ELSE NULL END
				WHERE session_player_id = :id
				"""))
				.param("away", away)
				.param("id", sessionPlayerId)
				.update();
	}

	// --- 판 ---

	/** 새 판의 마감 시각을 돌려준다. */
	public Instant insertRound(long roundId, Enum<?> phase, String stateJson, int deadlineSeconds) {
		return jdbc.sql(sql("""
				INSERT INTO ${p}_rounds (round_id, phase, state, deadline_at)
				VALUES (:id, :phase, CAST(:state AS jsonb), now() + make_interval(secs => :secs))
				RETURNING deadline_at
				"""))
				.param("id", roundId)
				.param("phase", phase.name())
				.param("state", stateJson)
				.param("secs", deadlineSeconds)
				.query((rs, n) -> Optional.ofNullable(instant(rs.getObject("deadline_at", OffsetDateTime.class))))
				.single()
				.orElse(null);
	}

	/**
	 * 끝난 판은 마감 시각을 지운다. resetSeconds가 null이면 마감 시각을 그대로 둔다(초이스·선언 도중).
	 * 저장한 뒤의 마감 시각(없으면 null)을 돌려준다.
	 */
	public Instant updateRound(long roundId, Enum<?> phase, String stateJson, Integer resetSeconds) {
		return jdbc.sql(sql("""
				UPDATE ${p}_rounds SET phase = :phase, state = CAST(:state AS jsonb),
					deadline_at = CASE
						WHEN :phase = 'SETTLED' THEN NULL
						WHEN CAST(:secs AS integer) IS NULL THEN deadline_at
						ELSE now() + make_interval(secs => CAST(:secs AS integer)) END
				WHERE round_id = :id
				RETURNING deadline_at
				"""))
				.param("phase", phase.name())
				.param("state", stateJson)
				.param("secs", resetSeconds, Types.INTEGER)
				.param("id", roundId)
				.query((rs, n) -> Optional.ofNullable(instant(rs.getObject("deadline_at", OffsetDateTime.class))))
				.single()
				.orElse(null);
	}

	/** 판 상태와 마감 시각을 한 번에 읽는다. */
	public Optional<RoundState> roundState(long roundId) {
		return jdbc.sql(sql("SELECT state::text AS state, deadline_at FROM ${p}_rounds WHERE round_id = :id"))
				.param("id", roundId)
				.query((rs, n) -> roundState(rs))
				.optional();
	}

	/** 방의 가장 최근 판(진행 중이거나 막 끝난 판)을 상태와 함께 한 번에 읽는다. */
	public Optional<LatestRound> latestRound(long roomId) {
		return jdbc.sql(sql("""
				SELECT g.id, g.round_no, g.status, g.version, pr.state::text AS state, pr.deadline_at
				FROM game_rounds g JOIN ${p}_rounds pr ON pr.round_id = g.id
				WHERE g.session_id = :id
				ORDER BY g.round_no DESC LIMIT 1
				"""))
				.param("id", roomId)
				.query((rs, n) -> new LatestRound(rs.getLong("id"), rs.getInt("round_no"), rs.getString("status"),
						rs.getLong("version"), roundState(rs)))
				.optional();
	}

	private static RoundState roundState(ResultSet rs) throws SQLException {
		return new RoundState(rs.getString("state"), instant(rs.getObject("deadline_at", OffsetDateTime.class)));
	}

	public boolean isDue(long roundId) {
		return jdbc.sql(sql("SELECT EXISTS (SELECT 1 FROM ${p}_rounds WHERE round_id = :id AND deadline_at <= now())"))
				.param("id", roundId)
				.query(Boolean.class)
				.single();
	}

	public List<Long> dueRounds() {
		return jdbc.sql(sql("SELECT round_id FROM ${p}_rounds WHERE deadline_at <= now() ORDER BY deadline_at"))
				.query(Long.class)
				.list();
	}

	// --- 베팅·팟 ---

	public long insertBet(long roundId, long sessionPlayerId, long stake) {
		return jdbc.sql(sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status)
				VALUES (:roundId, :playerId, '${game}', :stake, 'ACCEPTED')
				RETURNING id
				"""))
				.param("roundId", roundId)
				.param("playerId", sessionPlayerId)
				.param("stake", stake)
				.query(Long.class)
				.single();
	}

	public void addStake(long betId, long amount) {
		jdbc.sql("UPDATE bets SET stake_amount = stake_amount + :amount WHERE id = :id AND status = 'ACCEPTED'")
				.param("amount", amount)
				.param("id", betId)
				.update();
	}

	/** 좌석(session_player_id)별 이 판의 베팅. */
	public Map<Long, Bet> bets(long roundId) {
		Map<Long, Bet> bets = new LinkedHashMap<>();
		jdbc.sql("SELECT id, session_player_id, stake_amount FROM bets WHERE round_id = :id ORDER BY id")
				.param("id", roundId)
				.query((rs, n) -> Map.entry(rs.getLong("session_player_id"),
						new Bet(rs.getLong("id"), rs.getLong("stake_amount"))))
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

	/** 팟 한 줄(받은 사람은 게임별 저장소가 따로 적는다). */
	public void insertPot(long roundId, int potNo, long amount, long fee) {
		jdbc.sql(sql("INSERT INTO ${p}_pots (round_id, pot_no, amount, fee) VALUES (:roundId, :potNo, :amount, :fee)"))
				.param("roundId", roundId)
				.param("potNo", potNo)
				.param("amount", amount)
				.param("fee", fee)
				.update();
	}

	protected static Instant instant(OffsetDateTime time) {
		return time == null ? null : time.toInstant();
	}
}
