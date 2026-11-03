package com.voicedeal.crash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.both;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThan;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

/** 크래시 공유 테이블의 베팅·취소·출발·멈추기·자동 멈춤·터짐·100배·쉬기를 실제 DB에서 확인한다. 스케줄러는 꺼 두고 서비스를 직접 부른다. */
class CrashIntegrationTest extends PostgresIntegrationTest {

	@Autowired
	CrashService service;

	record Player(long id, ApiClient client) {
	}

	@BeforeEach
	void idle() {
		jdbc.sql("UPDATE crash_table SET phase = 'IDLE', phase_ends_at = NULL").update();
	}

	@Test
	void playersCashOutByHandOrAutomaticallyAndTheRestLoseWhenItCrashes() throws Exception {
		service.advance(1);
		long roundId = roundId();
		setCrashPoint(roundId, "3.00");
		Player a = player();
		Player b = player();
		Player c = player();
		a.client().get("/api/crash/table").andExpect(status().isOk()).andExpect(jsonPath("$.phase").value("BETTING"))
				.andExpect(jsonPath("$.bettingSeconds").value(10)).andExpect(jsonPath("$.crashPoint").doesNotExist())
				.andExpect(jsonPath("$.maxMultiplier").value(100.0));

		bet(a, roundId, 1_000, null).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(9_000));
		bet(a, roundId, 500, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_BET"));
		bet(b, roundId, 2_000, "2.00").andExpect(status().isOk());
		bet(c, roundId, 150, null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BET"));
		bet(c, roundId, 100, "1.00").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_AUTO_CASHOUT"));
		bet(c, roundId, 100, "2.505").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_AUTO_CASHOUT"));
		bet(c, roundId, 500, "5.00").andExpect(status().isOk());
		round(a, "cashout", roundId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_RUNNING"));
		// 마감 전에는 취소하고 다시 걸 수 있다.
		round(c, "cancel", roundId).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(10_000));
		bet(c, roundId, 500, "5.00").andExpect(status().isOk());

		expireBetting();
		assertThat(service.start()).isTrue();
		bet(c, roundId, 100, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BETTING_CLOSED"));
		round(c, "cancel", roundId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BETTING_CLOSED"));

		// 출발 뒤 약 7.0초(배수 2.01): b의 자동 멈춤 2.00이 지급되고, a는 직접 멈춘다.
		runFor(roundId, 7.0);
		service.autoCashout();
		assertThat(balance(b)).isEqualTo(8_000 + 4_000);
		// 요청이 도착한 순간(DB 시각)의 배수라 테스트가 도는 몇 ms만큼 더 오를 수 있다.
		round(a, "cashout", roundId).andExpect(status().isOk())
				.andExpect(jsonPath("$.multiplier", both(greaterThanOrEqualTo(2.01)).and(lessThan(2.1))));
		long paid = balance(a) - 9_000;
		assertThat(paid).isBetween(2_010L, 2_100L);
		round(a, "cashout", roundId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_CASHED_OUT"));
		a.client().get("/api/crash/table").andExpect(jsonPath("$.phase").value("RUNNING"))
				.andExpect(jsonPath("$.crashPoint").doesNotExist()).andExpect(jsonPath("$.myBet.cashout").value(paid / 1000.0))
				.andExpect(jsonPath("$.playerCount").value(3));

		// 3.00배(약 11초)에 터진다. c의 자동 멈춤 5.00은 닿지 못해 진다.
		runFor(roundId, 11.1);
		round(c, "cashout", roundId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CRASHED"));
		service.crash();
		assertThat(balance(c)).isEqualTo(9_500);
		c.client().get("/api/crash/table").andExpect(jsonPath("$.phase").value("SHOWING"))
				.andExpect(jsonPath("$.crashPoint").value(3.0)).andExpect(jsonPath("$.myBet.outcome").value("LOSE"))
				.andExpect(jsonPath("$.myBet.payout").value(0)).andExpect(jsonPath("$.history[0]").value(3.0))
				.andExpect(jsonPath("$.players[0].stake").value(2_000)).andExpect(jsonPath("$.players[0].cashout").value(2.0));
		assertThat(count("SELECT count(*) FROM bets b JOIN session_players sp ON sp.id = b.session_player_id "
				+ "WHERE b.round_id = :id AND b.status = 'ACCEPTED'", roundId)).isZero();

		// 결과를 다 보여 준 뒤 보는 사람이 없으면 쉬고, 누가 오면 다음 판을 연다.
		jdbc.sql("UPDATE crash_table SET phase_ends_at = now() - interval '1 second'").update();
		service.advance(0);
		a.client().get("/api/crash/table").andExpect(jsonPath("$.phase").value("IDLE"));
		service.advance(1);
		assertThat(roundId()).isGreaterThan(roundId);
		bet(a, roundId, 100, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_ROUND"));
	}

	@Test
	void reachingOneHundredPaysEveryoneStillInAtOneHundred() throws Exception {
		service.advance(1);
		long roundId = roundId();
		setCrashPoint(roundId, "100.00");
		Player a = player();
		Player b = player();
		bet(a, roundId, 100, null).andExpect(status().isOk());
		bet(b, roundId, 100, "100.00").andExpect(status().isOk());
		expireBetting();
		service.start();
		runFor(roundId, 46.1);
		service.crash();
		assertThat(balance(a)).isEqualTo(9_900 + 10_000);
		assertThat(balance(b)).isEqualTo(9_900 + 10_000);
	}

	@Test
	void instantCrashAtOneLosesEverything() throws Exception {
		service.advance(1);
		long roundId = roundId();
		setCrashPoint(roundId, "1.00");
		Player a = player();
		bet(a, roundId, 1_000, "1.01").andExpect(status().isOk());
		expireBetting();
		service.start();
		round(a, "cashout", roundId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CRASHED"));
		service.crash();
		assertThat(balance(a)).isEqualTo(9_000);
	}

	private Player player() throws Exception {
		String login = uniqueLoginId();
		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/signup", "{\"loginId\":\"" + login + "\",\"password\":\"correct-horse\",\"nickname\":\"크래시\"}")
				.andExpect(status().isCreated());
		long id = jdbc.sql("SELECT id FROM users WHERE login_id = :login").param("login", login).query(Long.class).single();
		return new Player(id, client);
	}

	private ResultActions bet(Player p, long roundId, long stake, String auto) throws Exception {
		return p.client().post("/api/crash/table/bets", "{\"requestId\":\"" + UUID.randomUUID() + "\",\"roundId\":" + roundId
				+ ",\"stake\":" + stake + (auto == null ? "" : ",\"autoCashout\":" + auto) + "}");
	}

	private ResultActions round(Player p, String action, long roundId) throws Exception {
		return p.client().post("/api/crash/table/" + action, "{\"requestId\":\"" + UUID.randomUUID() + "\",\"roundId\":" + roundId + "}");
	}

	private void setCrashPoint(long roundId, String point) {
		jdbc.sql("UPDATE crash_rounds SET crash_point = CAST(:p AS numeric) WHERE round_id = :id").param("p", point)
				.param("id", roundId).update();
	}

	private void expireBetting() {
		jdbc.sql("UPDATE crash_table SET phase_ends_at = now() - interval '1 second'").update();
	}

	/** 배수가 오르기 시작한 지 seconds초 지난 것처럼 만든다. */
	private void runFor(long roundId, double seconds) {
		jdbc.sql("UPDATE crash_rounds SET started_at = now() - make_interval(secs => :s) WHERE round_id = :id")
				.param("s", seconds).param("id", roundId).update();
	}

	private long roundId() {
		return jdbc.sql("SELECT round_id FROM crash_table").query(Long.class).single();
	}

	private long balance(Player p) {
		return count("SELECT chip_balance FROM users WHERE id = :id", p.id());
	}

	private long count(String sql, long id) {
		return jdbc.sql(sql).param("id", id).query(Long.class).single();
	}
}
