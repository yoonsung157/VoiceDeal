package com.voicedeal.game;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 한 요청에서 결과까지 끝나는 판(InstantRounds)은 판과 베팅을 처음부터 정산된 상태로 넣는다. 남는 줄은 IN_PROGRESS·ACCEPTED로
 * 넣고 곧바로 정산으로 고칠 때와 같다(판 version 1, settled_at·payout·outcome 채움, 같은 트랜잭션의 now()).
 */
@Repository
@Profile("!skeleton")
public class InstantRoundRepository {

	private final JdbcClient jdbc;

	public InstantRoundRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insertSettledRound(long sessionId, int roundNo, String rulesSnapshotJson) {
		return jdbc.sql("""
				INSERT INTO game_rounds (session_id, round_no, status, version, rules_snapshot, settled_at)
				VALUES (:sessionId, :roundNo, 'SETTLED', 1, CAST(:rules AS jsonb), now())
				RETURNING id
				""")
				.param("sessionId", sessionId)
				.param("roundNo", roundNo)
				.param("rules", rulesSnapshotJson)
				.query(Long.class)
				.single();
	}

	public long insertSettledBet(long roundId, long sessionPlayerId, String target, long stake, String outcome,
			long payout) {
		return jdbc.sql("""
				INSERT INTO bets (round_id, session_player_id, target, stake_amount, status, outcome, payout_amount, settled_at)
				VALUES (:roundId, :sessionPlayerId, :target, :stake, 'SETTLED', :outcome, :payout, now())
				RETURNING id
				""")
				.param("roundId", roundId)
				.param("sessionPlayerId", sessionPlayerId)
				.param("target", target)
				.param("stake", stake)
				.param("outcome", outcome)
				.param("payout", payout)
				.query(Long.class)
				.single();
	}
}
