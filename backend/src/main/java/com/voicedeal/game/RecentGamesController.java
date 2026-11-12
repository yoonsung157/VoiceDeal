package com.voicedeal.game;

import java.time.Instant;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.voicedeal.common.AuthenticatedUser;

/**
 * 로비의 "최근 플레이한 게임". 게임마다 마지막으로 건 시각(포커처럼 베팅 줄이 없는 게임은 자리에 앉은 시각)을 모아 최근 순으로 준다.
 * 모든 게임이 game_sessions·session_players를 쓰므로 게임별 표를 따로 보지 않는다.
 * 마지막 베팅 시각은 자리마다 인덱스(bets_session_player_created)의 끝만 읽는다. 예전에는 그 회원의 베팅을 모두 붙여 읽어서
 * 많이 플레이한 회원일수록 로비가 느려졌다(2026-11-12 백엔드 점검 2-4).
 */
@Profile("!skeleton")
@RestController
class RecentGamesController {

	static final int LIMIT = 4;

	record RecentGame(String game, Instant lastPlayedAt) {
	}

	private final JdbcClient jdbc;

	RecentGamesController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@GetMapping("/api/me/recent-games")
	List<RecentGame> recent(@AuthenticationPrincipal AuthenticatedUser user) {
		return jdbc.sql("""
				SELECT s.game_type, max(greatest(sp.joined_at,
				       (SELECT max(b.created_at) FROM bets b WHERE b.session_player_id = sp.id))) AS last_at
				FROM session_players sp
				JOIN game_sessions s ON s.id = sp.session_id
				WHERE sp.user_id = :user
				GROUP BY s.game_type
				ORDER BY last_at DESC
				LIMIT :limit
				""")
				.param("user", user.id()).param("limit", LIMIT)
				.query((rs, n) -> new RecentGame(rs.getString("game_type"), rs.getTimestamp("last_at").toInstant()))
				.list();
	}
}
