package com.voicedeal.admin;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.voicedeal.common.CleanupHistory;

/**
 * 운영 DB 크기와 큰 표, 정리 작업이 마지막으로 돈 결과. 정리가 실제로 돌고 DB가 계속 커지지 않는지 DB를 직접 열지 않고 본다.
 * 표 크기는 인덱스·TOAST까지 합친 값(pg_total_relation_size)이고, 줄 수는 통계로 센 대략값(n_live_tup)이라 전체를 세지 않는다.
 */
@Component
@Profile("!skeleton")
public class AdminDatabaseStatus {

	static final int TOP_TABLES = 6;

	public record Table(String name, long totalBytes, long rows) {
	}

	public record Status(long totalBytes, List<Table> tables, List<CleanupHistory.Entry> cleanup) {
	}

	private final JdbcClient jdbc;
	private final CleanupHistory history;

	public AdminDatabaseStatus(JdbcClient jdbc, CleanupHistory history) {
		this.jdbc = jdbc;
		this.history = history;
	}

	public Status read() {
		long total = jdbc.sql("SELECT pg_database_size(current_database())").query(Long.class).single();
		List<Table> tables = jdbc.sql("""
				SELECT c.relname AS name, pg_total_relation_size(c.oid) AS total_bytes, coalesce(s.n_live_tup, 0) AS row_count
				FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				LEFT JOIN pg_stat_user_tables s ON s.relid = c.oid
				WHERE c.relkind IN ('r', 'p') AND n.nspname = current_schema() AND c.relname <> 'flyway_schema_history'
				ORDER BY total_bytes DESC, c.relname LIMIT :top
				""")
				.param("top", TOP_TABLES)
				.query((rs, i) -> new Table(rs.getString("name"), rs.getLong("total_bytes"), rs.getLong("row_count")))
				.list();
		return new Status(total, tables, history.entries());
	}
}
