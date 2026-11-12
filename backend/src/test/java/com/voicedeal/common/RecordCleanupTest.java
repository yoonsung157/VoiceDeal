package com.voicedeal.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import com.voicedeal.crash.CrashService;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

/** 쌓이는 기록 정리: 처리한 신고 사진 30일, 요청 응답 7일, 베팅 없는 공유 판 하루. 잔액과 맞춰 볼 기록은 남는지 실제 DB에서 확인한다. */
class RecordCleanupTest extends PostgresIntegrationTest {

	@Autowired
	RecordCleanupService cleanup;

	@Autowired
	CrashService crash;

	record Player(long id, ApiClient client) {
	}

	@BeforeEach
	void idle() {
		jdbc.sql("UPDATE crash_table SET phase = 'IDLE', phase_ends_at = NULL").update();
	}

	@Test
	void resolvedReportPhotosGoThirtyDaysAfterResolvingAndTheReportStays() throws Exception {
		Player a = player();
		long old = report(a, "30일 전에 처리", "31 days");
		long recent = report(a, "어제 처리", "1 day");
		long open = report(a, "아직 처리 안 함", null);

		assertThat(cleanup.purgeResolvedReportImages()).isGreaterThanOrEqualTo(2);
		assertThat(images(old)).isZero();
		assertThat(images(recent)).isEqualTo(2);
		assertThat(images(open)).isEqualTo(2);
		assertThat(jdbc.sql("SELECT message FROM error_reports WHERE id = :id").param("id", old).query(String.class).single())
				.isEqualTo("30일 전에 처리");
		assertThat(cleanup.purgeResolvedReportImages()).isZero();

		// 처리하지 않은 신고도 90일이 지나면 사진만 지운다(2026-11-11 점검 ⑱).
		long stale = report(a, "90일 넘게 처리 안 함", null);
		jdbc.sql("UPDATE error_reports SET created_at = now() - interval '91 days' WHERE id = :id").param("id", stale).update();
		assertThat(cleanup.purgeResolvedReportImages()).isGreaterThanOrEqualTo(2);
		assertThat(images(stale)).isZero();
		assertThat(images(open)).isEqualTo(2);
	}

	@Test
	void requestRepliesAreEmptiedAfterSevenDaysButTheRequestAndChipsStay() throws Exception {
		crash.advance(1);
		long roundId = currentRound();
		Player a = player();
		Player b = player();
		UUID oldRequest = UUID.randomUUID();
		UUID newRequest = UUID.randomUUID();
		bet(a, oldRequest, roundId).andExpect(status().isOk());
		bet(b, newRequest, roundId).andExpect(status().isOk());
		jdbc.sql("UPDATE action_requests SET completed_at = completed_at - interval '8 days' WHERE request_id = :r")
				.param("r", oldRequest).update();

		assertThat(cleanup.expireRequestReplies()).isGreaterThanOrEqualTo(1);
		// 같은 요청을 다시 보내도 다시 걸지 않고, 결과 조회도 오래됐다고 답한다.
		bet(a, oldRequest, roundId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_EXPIRED"));
		a.client().get("/api/requests/" + oldRequest).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("REQUEST_EXPIRED"));
		assertThat(balance(a)).isEqualTo(9_000);
		assertThat(count("SELECT count(*) FROM chip_transactions t JOIN action_requests r ON r.id = t.action_request_id "
				+ "WHERE r.request_id = '" + oldRequest + "'")).isOne();
		// 7일이 안 된 요청은 그대로 다시 보여 준다.
		bet(b, newRequest, roundId).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(9_000));
		b.client().get("/api/requests/" + newRequest).andExpect(status().isOk());
		assertThat(cleanup.expireRequestReplies()).isZero();
	}

	@Test
	void emptySharedRoundsGoADayAfterTheyEndButRoundsWithBetsAndTheCurrentRoundStay() throws Exception {
		// 베팅이 있는 크래시 판.
		crash.advance(1);
		long withBet = currentRound();
		jdbc.sql("UPDATE crash_rounds SET crash_point = 1.00 WHERE round_id = :id").param("id", withBet).update();
		bet(player(), UUID.randomUUID(), withBet).andExpect(status().isOk());
		jdbc.sql("UPDATE crash_table SET phase_ends_at = now() - interval '1 second'").update();
		crash.start();
		crash.crash();
		// 베팅 없는 크래시 판과 드래곤 타이거 판(결과 없이 끝난 것처럼 넣는다), 하루가 안 된 베팅 없는 판.
		long emptyCrash = emptyRound("CRASH", "2 days");
		long emptyDragonTiger = emptyRound("DRAGON_TIGER", "2 days");
		long emptyRace = emptyRound("RACCOON_RACE", "2 days");
		long freshEmpty = emptyRound("CRASH", "1 hour");
		// 지금 테이블이 가리키는 판은 오래되고 비어 있어도 남긴다.
		long current = emptyRound("DRAGON_TIGER", "3 days");
		jdbc.sql("UPDATE live_tables SET round_id = :id WHERE game_type = 'DRAGON_TIGER'").param("id", current).update();
		jdbc.sql("UPDATE game_rounds SET settled_at = now() - interval '2 days' WHERE id = :id").param("id", withBet).update();

		assertThat(RecordCleanup.drain(cleanup::purgeEmptySharedRounds)).isGreaterThanOrEqualTo(2);
		assertThat(exists(emptyCrash)).isFalse();
		assertThat(exists(emptyDragonTiger)).isFalse();
		assertThat(count("SELECT count(*) FROM crash_rounds WHERE round_id = " + emptyCrash)).isZero();
		assertThat(exists(emptyRace)).isFalse();
		assertThat(count("SELECT count(*) FROM raccoon_race_rounds WHERE round_id = " + emptyRace)).isZero();
		assertThat(count("SELECT count(*) FROM live_table_rounds WHERE round_id = " + emptyDragonTiger)).isZero();
		assertThat(exists(withBet)).isTrue();
		assertThat(exists(freshEmpty)).isTrue();
		assertThat(exists(current)).isTrue();
		assertThat(cleanup.purgeEmptySharedRounds()).isZero();
	}

	private long report(Player p, String message, String resolvedAgo) {
		long request = jdbc.sql("""
				INSERT INTO action_requests (user_id, request_id, action_type, request_hash, response_body)
				VALUES (:user, :request, 'ERROR_REPORT', repeat('a', 64), '{}') RETURNING id
				""").param("user", p.id()).param("request", UUID.randomUUID()).query(Long.class).single();
		long id = jdbc.sql("""
				INSERT INTO error_reports (user_id, action_request_id, message, resolved_by, resolved_at)
				VALUES (:user, :request, :message, CASE WHEN CAST(:ago AS interval) IS NULL THEN NULL ELSE :user END,
				        now() - CAST(:ago AS interval)) RETURNING id
				""").param("user", p.id()).param("request", request).param("message", message).param("ago", resolvedAgo)
				.query(Long.class).single();
		for (int position = 1; position <= 2; position++) {
			jdbc.sql("INSERT INTO error_report_images (report_id, position, mime_type, data) VALUES (:id, :p, 'image/png', '\\x89504e47')")
					.param("id", id).param("p", position).update();
		}
		return id;
	}

	private long emptyRound(String gameType, String endedAgo) {
		String session = gameType.equals("CRASH") ? "SELECT session_id FROM crash_table"
				: gameType.equals("RACCOON_RACE") ? "SELECT session_id FROM raccoon_race_table"
				: "SELECT session_id FROM live_tables WHERE game_type = '" + gameType + "'";
		long id = jdbc.sql("""
				INSERT INTO game_rounds (session_id, round_no, status, rules_snapshot, started_at, settled_at)
				SELECT s.session_id, (SELECT COALESCE(max(round_no), 0) + 1 FROM game_rounds WHERE session_id = s.session_id),
				       'SETTLED', '{}', now() - CAST(:ago AS interval), now() - CAST(:ago AS interval)
				FROM (%s) s RETURNING id
				""".formatted(session)).param("ago", endedAgo).query(Long.class).single();
		if (gameType.equals("CRASH")) {
			jdbc.sql("INSERT INTO crash_rounds (round_id, crash_point) VALUES (:id, 2.00)").param("id", id).update();
		} else if (gameType.equals("RACCOON_RACE")) {
			jdbc.sql("INSERT INTO raccoon_race_rounds (round_id, winner, splits) VALUES (:id, 1, '[[1],[2],[3]]')").param("id", id).update();
		} else {
			jdbc.sql("INSERT INTO live_table_rounds (round_id, game_type, shoe_no, betting_ends_at) VALUES (:id, :g, 1, now())")
					.param("id", id).param("g", gameType).update();
		}
		return id;
	}

	private Player player() throws Exception {
		String login = uniqueLoginId();
		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/signup", "{\"loginId\":\"" + login + "\",\"password\":\"correct-horse\",\"nickname\":\"정리\"}")
				.andExpect(status().isCreated());
		long id = jdbc.sql("SELECT id FROM users WHERE login_id = :login").param("login", login).query(Long.class).single();
		return new Player(id, client);
	}

	private ResultActions bet(Player p, UUID requestId, long roundId) throws Exception {
		return p.client().post("/api/crash/table/bets", "{\"requestId\":\"" + requestId + "\",\"roundId\":" + roundId + ",\"stake\":1000}");
	}

	private long currentRound() {
		return jdbc.sql("SELECT round_id FROM crash_table").query(Long.class).single();
	}

	private boolean exists(long roundId) {
		return count("SELECT count(*) FROM game_rounds WHERE id = " + roundId) == 1;
	}

	private long images(long reportId) {
		return count("SELECT count(*) FROM error_report_images WHERE report_id = " + reportId);
	}

	private long balance(Player p) {
		return count("SELECT chip_balance FROM users WHERE id = " + p.id());
	}

	private long count(String sql) {
		return jdbc.sql(sql).query(Long.class).single();
	}
}
