package com.voicedeal.support;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Drops throwaway test schemas that an interrupted run left behind in voicedeal_test.
 * Integration tests name their schema "vd_<tag>_<32 hex>" and drop it when they finish; a test JVM that is
 * killed never gets there. A schema counts as stale when its newest Flyway migration is older than the cut-off,
 * so a run that another session started a moment ago is never touched. Schemas without a Flyway history
 * (age unknown) and hand-made ones such as vd_local_check or vd_chk_* do not match and are kept.
 */
public final class StaleTestSchemas {

	static final String NAME_PATTERN = "^vd_[a-z0-9]+_[0-9a-f]{32}$";

	private StaleTestSchemas() {
	}

	/** Drops matching schemas whose last migration is older than {@code age}; returns their names. */
	public static List<String> dropOlderThan(Connection connection, Duration age) throws SQLException {
		List<String> candidates = new ArrayList<>();
		try (PreparedStatement find = connection.prepareStatement("""
				SELECT n.nspname FROM pg_namespace n
				JOIN pg_class c ON c.relnamespace = n.oid AND c.relname = 'flyway_schema_history' AND c.relkind = 'r'
				WHERE n.nspname ~ ?
				ORDER BY n.nspname
				""")) {
			find.setString(1, NAME_PATTERN);
			try (ResultSet rows = find.executeQuery()) {
				while (rows.next()) candidates.add(rows.getString(1));
			}
		}
		List<String> dropped = new ArrayList<>();
		for (String schema : candidates) {
			if (!olderThan(connection, schema, age)) continue;
			try (Statement drop = connection.createStatement()) {
				drop.execute("DROP SCHEMA IF EXISTS \"" + schema + "\" CASCADE");
				dropped.add(schema);
			} catch (SQLException e) {
				// Another run may be dropping the same schema at the same time; leave it for the next run.
				System.err.println("Could not drop stale test schema " + schema + ": " + e.getMessage());
			}
		}
		return dropped;
	}

	private static boolean olderThan(Connection connection, String schema, Duration age) {
		// The name comes from NAME_PATTERN (letters, digits, underscore), so quoting it is safe.
		String sql = "SELECT max(installed_on) < now() - make_interval(secs => ?) FROM \"" + schema + "\".flyway_schema_history";
		try (PreparedStatement check = connection.prepareStatement(sql)) {
			check.setLong(1, age.toSeconds());
			try (ResultSet row = check.executeQuery()) {
				return row.next() && row.getBoolean(1);
			}
		} catch (SQLException e) {
			return false; // dropped meanwhile or unreadable: keep
		}
	}
}
