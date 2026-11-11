package com.voicedeal.user;

import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로비 칩 랭킹(2026-11-03 사용자 지시 "메인페이지에 랭킹도 넣자 상위 3명만"). 지금 잔액이 많은 순서로 3명을 보여 준다.
 * 관리자(잔액을 마음대로 바꿀 수 있음)와 정지·탈퇴 회원은 뺀다. 잔액이 같으면 먼저 가입한 사람이 위다.
 * 로그인하지 않아도 로비에서 볼 수 있도록 공개하며, 닉네임·잔액·닉네임 테두리만 내보낸다.
 */
@Profile("!skeleton")
@RestController
class RankingController {

	static final int SIZE = 3;

	record Entry(int rank, String nickname, long balance, String nameFrame, String nameColor) {
	}

	record Ranking(List<Entry> items) {
	}

	private final JdbcClient jdbc;

	RankingController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@GetMapping("/api/ranking")
	Ranking ranking() {
		List<Entry> items = jdbc.sql("""
				SELECT nickname, chip_balance, name_frame, name_color FROM users
				WHERE status = 'ACTIVE' AND role <> 'ADMIN'
				ORDER BY chip_balance DESC, id ASC LIMIT :size
				""")
				.param("size", SIZE)
				.query((rs, n) -> new Entry(n + 1, rs.getString("nickname"), rs.getLong("chip_balance"), rs.getString("name_frame"), rs.getString("name_color")))
				.list();
		return new Ranking(items);
	}
}
