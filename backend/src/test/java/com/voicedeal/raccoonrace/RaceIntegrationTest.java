package com.voicedeal.raccoonrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

/** 너구리 경주 공유 테이블의 베팅·취소·출발·정산·쉬기를 실제 DB에서 확인한다. 스케줄러는 꺼 두고 서비스를 직접 부른다. */
class RaceIntegrationTest extends PostgresIntegrationTest {

	@Autowired
	RaceService service;

	record Player(long id, ApiClient client) {
	}

	@BeforeEach
	void idle() {
		jdbc.sql("UPDATE raccoon_race_table SET phase = 'IDLE', phase_ends_at = NULL").update();
	}

	@Test
	void whoeverPickedTheWinnerGetsTwoPointNineTimesAndTheRestLose() throws Exception {
		service.advance(1);
		long roundId = roundId();
		jdbc.sql("UPDATE raccoon_race_rounds SET winner = 2 WHERE round_id = :id").param("id", roundId).update();
		Player a = player();
		Player b = player();
		Player c = player();
		// 베팅 중에는 1등도 구간 시각도 내보내지 않는다.
		a.client().get("/api/raccoon-race/table").andExpect(status().isOk()).andExpect(jsonPath("$.phase").value("BETTING"))
				.andExpect(jsonPath("$.bettingSeconds").value(15)).andExpect(jsonPath("$.payout").value(2.9))
				.andExpect(jsonPath("$.winner").doesNotExist()).andExpect(jsonPath("$.splits").doesNotExist());

		bet(a, roundId, 2, 1_000).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(9_000));
		bet(a, roundId, 1, 500).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_BET"));
		bet(b, roundId, 4, 500).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_LANE"));
		bet(b, roundId, 1, 150).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BET"));
		bet(b, roundId, 1, 2_000).andExpect(status().isOk());
		bet(c, roundId, 3, 500).andExpect(status().isOk());
		// 마감 전에는 취소하고 다른 너구리에 다시 걸 수 있다.
		cancel(c, roundId).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(10_000));
		bet(c, roundId, 2, 500).andExpect(status().isOk());
		a.client().get("/api/raccoon-race/table").andExpect(jsonPath("$.laneTotals[0]").value(2_000))
				.andExpect(jsonPath("$.laneTotals[1]").value(1_500)).andExpect(jsonPath("$.laneTotals[2]").value(0))
				.andExpect(jsonPath("$.playerCount").value(3)).andExpect(jsonPath("$.myBet.lane").value(2));

		expireBetting();
		assertThat(service.start()).isTrue();
		bet(c, roundId, 1, 100).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BETTING_CLOSED"));
		cancel(c, roundId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BETTING_CLOSED"));
		// 달리는 중에는 구간 시각만 보이고 1등은 아직 숨긴다. 끝나기 전에는 정산하지 않는다.
		a.client().get("/api/raccoon-race/table").andExpect(jsonPath("$.phase").value("RUNNING"))
				.andExpect(jsonPath("$.splits.length()").value(3)).andExpect(jsonPath("$.splits[0].length()").value(8))
				.andExpect(jsonPath("$.winner").doesNotExist()).andExpect(jsonPath("$.startedAt").isString());
		service.finish();
		assertThat(balance(a)).isEqualTo(9_000);

		jdbc.sql("UPDATE raccoon_race_table SET phase_ends_at = now() - interval '1 second'").update();
		service.finish();
		assertThat(balance(a)).isEqualTo(9_000 + 2_900);
		assertThat(balance(b)).isEqualTo(8_000);
		assertThat(balance(c)).isEqualTo(9_500 + 1_450);
		a.client().get("/api/raccoon-race/table").andExpect(jsonPath("$.phase").value("SHOWING"))
				.andExpect(jsonPath("$.winner").value(2)).andExpect(jsonPath("$.myBet.outcome").value("WIN"))
				.andExpect(jsonPath("$.myBet.payout").value(2_900)).andExpect(jsonPath("$.history[0]").value(2));
		b.client().get("/api/raccoon-race/table").andExpect(jsonPath("$.myBet.outcome").value("LOSE"));
		// 두 번 정산해도 한 번만 지급한다.
		service.finish();
		assertThat(balance(a)).isEqualTo(11_900);

		// 결과를 다 보여 준 뒤 보는 사람이 없으면 쉬고, 누가 오면 다음 판을 연다.
		jdbc.sql("UPDATE raccoon_race_table SET phase_ends_at = now() - interval '1 second'").update();
		service.advance(0);
		a.client().get("/api/raccoon-race/table").andExpect(jsonPath("$.phase").value("IDLE")).andExpect(jsonPath("$.winner").value(2));
		service.advance(1);
		assertThat(roundId()).isGreaterThan(roundId);
		bet(a, roundId, 1, 100).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_ROUND"));
	}

	@Test
	void raceLastsUntilTheLastRaccoonFinishes() {
		service.advance(1);
		long roundId = roundId();
		expireBetting();
		service.start();
		double seconds = jdbc.sql("SELECT EXTRACT(EPOCH FROM (phase_ends_at - now()))::double precision FROM raccoon_race_table")
				.query(Double.class).single();
		assertThat(seconds).isBetween(6.6, 7.5 + 1.2 + 0.7);
		assertThat(jdbc.sql("SELECT count(*) FROM raccoon_race_rounds WHERE round_id = :id AND started_at IS NOT NULL")
				.param("id", roundId).query(Integer.class).single()).isEqualTo(1);
	}

	private Player player() throws Exception {
		String login = uniqueLoginId();
		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/signup", "{\"loginId\":\"" + login + "\",\"password\":\"correct-horse\",\"nickname\":\"경주\"}")
				.andExpect(status().isCreated());
		long id = jdbc.sql("SELECT id FROM users WHERE login_id = :login").param("login", login).query(Long.class).single();
		return new Player(id, client);
	}

	private ResultActions bet(Player p, long roundId, int lane, long stake) throws Exception {
		return p.client().post("/api/raccoon-race/table/bets", "{\"requestId\":\"" + UUID.randomUUID() + "\",\"roundId\":" + roundId
				+ ",\"lane\":" + lane + ",\"stake\":" + stake + "}");
	}

	private ResultActions cancel(Player p, long roundId) throws Exception {
		return p.client().post("/api/raccoon-race/table/cancel", "{\"requestId\":\"" + UUID.randomUUID() + "\",\"roundId\":" + roundId + "}");
	}

	private void expireBetting() {
		jdbc.sql("UPDATE raccoon_race_table SET phase_ends_at = now() - interval '1 second'").update();
	}

	private long roundId() {
		return jdbc.sql("SELECT round_id FROM raccoon_race_table").query(Long.class).single();
	}

	private long balance(Player p) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = :id").param("id", p.id()).query(Long.class).single();
	}
}
