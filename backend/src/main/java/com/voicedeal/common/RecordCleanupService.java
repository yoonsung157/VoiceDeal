package com.voicedeal.common;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계속 쌓이는 기록 정리(2026-11-03 사용자 결정 "ㅇㅇ 그렇게 하자", 추천안 그대로).
 * 칩 거래·베팅이 있는 판·회원·관리자 기록처럼 잔액과 맞춰 볼 기록은 지우지 않는다.
 * <ul>
 * <li>처리한 오류 신고의 사진: 처리하고 30일 뒤 사진만 지운다(신고 글·처리 기록은 남김).</li>
 * <li>요청 기록: 칩 거래 등이 참조해 줄은 남기고, 7일 지난 저장 응답만 {@link ActionRequestRepository#EXPIRED}로 비운다.</li>
 * <li>공유 판(바카라·드래곤 타이거·크래시·너구리 경주): 아무도 베팅하지 않은 판은 끝나고 하루 뒤 지운다(지금 판은 남김).</li>
 * <li>친구 게임 초대: 만든 지 하루 지난 초대는 지운다(칩과 상관없고, 받아들인 초대의 방은 그대로 남는다).</li>
 * </ul>
 * 한 번에 많이 잠그지 않게 묶음으로 나눠 처리한다. {@link RecordCleanup}이 한 시간마다 부른다.
 */
@Service
@Profile("!skeleton")
public class RecordCleanupService {

	static final String REPORT_IMAGES_KEEP = "30 days";
	/** 처리하지 않은 신고의 사진도 이만큼 지나면 지운다(관리자가 그 안에 본다고 보고). */
	static final String OPEN_REPORT_IMAGES_KEEP = "90 days";
	static final String REQUEST_REPLY_KEEP = "7 days";
	static final String EMPTY_ROUND_KEEP = "1 day";
	static final String INVITE_KEEP = "1 day";
	static final int BATCH = 1000;
	// 공유 판에 딸린 표. 베팅이 없는 판에는 이것들만 붙어 있다(bets는 없음을 확인하고 고른다).
	private static final List<String> ROUND_DETAILS = List.of("baccarat_results", "dragon_tiger_results", "live_table_rounds",
			"crash_rounds", "raccoon_race_rounds");

	private final JdbcClient jdbc;

	public RecordCleanupService(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * 처리하고 30일 지난 신고와, 처리하지 않은 채 90일 지난 신고의 사진을 지우고 지운 장 수를 돌려준다(신고 글은 남김).
	 * 예전에는 처리하지 않은 신고의 사진이 영원히 남았다(2026-11-11 점검 ⑱).
	 */
	@Transactional
	public int purgeResolvedReportImages() {
		return jdbc.sql("""
				DELETE FROM error_report_images i USING error_reports r
				WHERE r.id = i.report_id AND (r.resolved_at <= now() - CAST(:keep AS interval)
				  OR (r.resolved_at IS NULL AND r.created_at <= now() - CAST(:openKeep AS interval)))
				""")
				.param("keep", REPORT_IMAGES_KEEP)
				.param("openKeep", OPEN_REPORT_IMAGES_KEEP)
				.update();
	}

	/**
	 * 7일 지난 요청의 저장 응답을 한 묶음 비우고 비운 개수를 돌려준다.
	 * 안쪽 조건은 V37 부분 인덱스와 같은 글자 그대로여야 인덱스를 쓴다({@link ActionRequestRepository#EXPIRED}와 같은 값).
	 */
	@Transactional
	public int expireRequestReplies() {
		return jdbc.sql("""
				UPDATE action_requests SET response_body = CAST(:expired AS jsonb)
				WHERE id IN (SELECT id FROM action_requests
				             WHERE completed_at <= now() - CAST(:keep AS interval)
				               AND response_body <> '{"expired": true}'::jsonb
				             ORDER BY completed_at LIMIT :batch)
				""")
				.param("expired", ActionRequestRepository.EXPIRED)
				.param("keep", REQUEST_REPLY_KEEP)
				.param("batch", BATCH)
				.update();
	}

	/** 아무도 베팅하지 않고 끝난 지 하루 지난 공유 판을 한 묶음 지우고 지운 판 수를 돌려준다. */
	@Transactional
	public int purgeEmptySharedRounds() {
		List<Long> rounds = jdbc.sql("""
				SELECT r.id FROM game_rounds r
				WHERE r.session_id IN (SELECT session_id FROM live_tables UNION ALL SELECT session_id FROM crash_table
				                     UNION ALL SELECT session_id FROM raccoon_race_table)
				  AND r.status <> 'IN_PROGRESS' AND r.settled_at <= now() - CAST(:keep AS interval)
				  AND NOT EXISTS (SELECT 1 FROM bets b WHERE b.round_id = r.id)
				  AND NOT EXISTS (SELECT 1 FROM live_tables t WHERE t.round_id = r.id)
				  AND NOT EXISTS (SELECT 1 FROM crash_table t WHERE t.round_id = r.id)
				  AND NOT EXISTS (SELECT 1 FROM raccoon_race_table t WHERE t.round_id = r.id)
				ORDER BY r.id LIMIT :batch
				""")
				.param("keep", EMPTY_ROUND_KEEP)
				.param("batch", BATCH)
				.query(Long.class)
				.list();
		if (rounds.isEmpty()) {
			return 0;
		}
		for (String table : ROUND_DETAILS) {
			jdbc.sql("DELETE FROM " + table + " WHERE round_id IN (:ids)").param("ids", rounds).update();
		}
		return jdbc.sql("DELETE FROM game_rounds WHERE id IN (:ids)").param("ids", rounds).update();
	}

	/** 만든 지 하루 지난 게임 초대를 한 묶음 지우고 지운 개수를 돌려준다. */
	@Transactional
	public int purgeOldInvites() {
		return jdbc.sql("""
				DELETE FROM game_invites WHERE id IN (SELECT id FROM game_invites
				             WHERE created_at <= now() - CAST(:keep AS interval) ORDER BY created_at LIMIT :batch)
				""")
				.param("keep", INVITE_KEEP)
				.param("batch", BATCH)
				.update();
	}
}
