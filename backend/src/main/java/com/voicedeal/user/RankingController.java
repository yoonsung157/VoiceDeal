package com.voicedeal.user;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로비 칩 랭킹(2026-11-03 사용자 지시 "메인페이지에 랭킹도 넣자 상위 3명만"). 지금 잔액이 많은 순서로 3명을 보여 준다.
 * 관리자(잔액을 마음대로 바꿀 수 있음)와 정지·탈퇴 회원은 뺀다. 잔액이 같으면 먼저 가입한 사람이 위다.
 * 로그인하지 않아도 로비에서 볼 수 있도록 공개하며, 닉네임·잔액·닉네임 테두리만 내보낸다.
 * 조회할 때마다 회원 전체를 정렬하지 않도록 결과를 잠깐(기본 15초) 기억한다(2026-11-12 백엔드 점검 2-5).
 * 잔액에 인덱스를 두지 않은 것은 잔액이 베팅마다 바뀌어 모든 베팅의 쓰기가 무거워지기 때문이다.
 */
@Profile("!skeleton")
@RestController
class RankingController {

	static final int SIZE = 3;

	record Entry(int rank, String nickname, long balance, String nameFrame, String nameColor) {
	}

	record Ranking(List<Entry> items) {
	}

	private record Cached(Ranking ranking, long loadedAtNanos) {
	}

	private final JdbcClient jdbc;
	private final long cacheNanos;
	private volatile Cached cached;

	RankingController(JdbcClient jdbc, @Value("${voicedeal.ranking.cache-seconds:15}") int cacheSeconds) {
		this.jdbc = jdbc;
		this.cacheNanos = cacheSeconds * 1_000_000_000L;
	}

	@GetMapping("/api/ranking")
	Ranking ranking() {
		Cached current = cached;
		long now = System.nanoTime();
		if (current != null && now - current.loadedAtNanos() < cacheNanos) {
			return current.ranking();
		}
		// 동시에 여러 요청이 기억이 끝난 것을 보면 각자 한 번씩 읽을 수 있다. 결과는 같으므로 따로 막지 않는다.
		Ranking fresh = load();
		cached = new Cached(fresh, now);
		return fresh;
	}

	private Ranking load() {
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
