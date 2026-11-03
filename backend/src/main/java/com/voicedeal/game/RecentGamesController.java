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
				SELECT s.game_type, max(greatest(sp.joined_at, b.created_at)) AS last_at
				FROM session_players sp
				JOIN game_sessions s ON s.id = sp.session_id
				LEFT JOIN bets b ON b.session_player_id = sp.id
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
