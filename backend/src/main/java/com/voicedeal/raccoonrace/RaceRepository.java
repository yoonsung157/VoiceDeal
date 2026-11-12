package com.voicedeal.raccoonrace;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.voicedeal.livetable.PhasedTable;
import com.voicedeal.livetable.RoundTableRepository;

/**
 * 너구리 경주 테이블(raccoon_race_table·raccoon_race_rounds). 마감·도착 비교는 DB 시각(now())으로 한다.
 * 단계·정산·참가자 읽기는 {@link RoundTableRepository}가 크래시와 함께 맡는다.
 */
@Repository
@Profile("!skeleton")
public class RaceRepository extends RoundTableRepository<RaceRepository.Table, RaceRepository.Bet> {

	/** open은 BETTING이면서 마감 전인지, due는 지금 단계의 끝 시각이 지났는지다. race는 판이 있을 때만 있다. */
	public record Table(long sessionId, String phase, Long roundId, OffsetDateTime phaseEndsAt, OffsetDateTime startedAt,
			RaceRules.Race race, boolean open, boolean due, OffsetDateTime serverNow, Double remaining) implements PhasedTable {
	}

	/** 경주 한 판의 베팅. lane은 1~3. */
	public record Bet(long id, long userId, String nickname, int lane, long stake, String status, String outcome, Long payout)
			implements RoundTableRepository.Bet {
	}

	private static final String SELECT_TABLE = """
			SELECT t.session_id, t.phase, t.round_id, t.phase_ends_at, r.started_at, r.winner, r.splits::text AS splits,
			       (t.phase = 'BETTING' AND t.phase_ends_at > now()) AS open,
			       (t.phase_ends_at IS NOT NULL AND t.phase_ends_at <= now()) AS due,
			       now() AS server_now, EXTRACT(EPOCH FROM (t.phase_ends_at - now()))::double precision AS remaining
			""";
	private static final String BET_COLUMNS = """
			SELECT b.id, sp.user_id, u.nickname, b.target, b.stake_amount, b.status, b.outcome, b.payout_amount
			FROM bets b JOIN session_players sp ON sp.id = b.session_player_id JOIN users u ON u.id = sp.user_id
			WHERE b.round_id = :roundId AND b.status <> 'REFUNDED'
			""";

	public RaceRepository(JdbcClient jdbc) {
		super(jdbc, "raccoon_race_table", "raccoon_race_rounds", "finished_at", SELECT_TABLE, BET_COLUMNS,
				(rs, n) -> table(rs), (rs, n) -> bet(rs));
	}

	private static Table table(ResultSet rs) throws SQLException {
		String splits = rs.getString("splits");
		RaceRules.Race race = splits == null ? null : new RaceRules.Race(rs.getInt("winner"), parseSplits(splits));
		return new Table(rs.getLong("session_id"), rs.getString("phase"), rs.getObject("round_id", Long.class),
				rs.getObject("phase_ends_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
				race, rs.getBoolean("open"), rs.getBoolean("due"), rs.getObject("server_now", OffsetDateTime.class),
				rs.getObject("remaining", Double.class));
	}

	private static Bet bet(ResultSet rs) throws SQLException {
		return new Bet(rs.getLong("id"), rs.getLong("user_id"), rs.getString("nickname"), RaceRules.lane(rs.getString("target")),
				rs.getLong("stake_amount"), rs.getString("status"), rs.getString("outcome"), rs.getObject("payout_amount", Long.class));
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

	public void insertRound(long roundId, RaceRules.Race race) {
		jdbc.sql("INSERT INTO raccoon_race_rounds (round_id, winner, splits) VALUES (:roundId, :winner, CAST(:splits AS jsonb))")
				.param("roundId", roundId)
				.param("winner", race.winner())
				.param("splits", RaceRules.splitsJson(race))
				.update();
	}

	/** 최근 1등 너구리(새것부터). */
	public List<Integer> history(long sessionId, int limit) {
		return history("winner", Integer.class, sessionId, limit);
	}
}
