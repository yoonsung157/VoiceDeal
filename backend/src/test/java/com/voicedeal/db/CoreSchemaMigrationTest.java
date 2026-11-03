package com.voicedeal.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Applies the real migrations to a throwaway schema in the voicedeal_test database
 * (scripts/local-db.ps1 test-db, test-env). Skipped when TEST_DB_URL is not set.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CoreSchemaMigrationTest {

	private final String url = System.getenv("TEST_DB_URL");
	private final String user = System.getenv("TEST_DB_USER");
	private final String password = System.getenv("TEST_DB_PASSWORD");
	private final String schema = "vd_test_" + UUID.randomUUID().toString().replace("-", "");
	private Connection connection;
	private static final int LATEST_VERSION = 35;
	/** 버전 없이 돌며 고칠 때마다 다시 도는 반복 마이그레이션(R__) 수. 지금은 상점 가격표 하나. */
	private static final int REPEATABLE = 1;

	private Flyway flyway() {
		return Flyway.configure().dataSource(url, user, password).schemas(schema).createSchemas(true).load();
	}

	@BeforeAll
	void migrate() {
		// 다른 세션이 예약한 번호가 아직 안 들어와 번호가 빌 수 있어(V34 예약 중 V35 먼저) 개수 대신 마지막 버전을 본다.
		var result = flyway().migrate();
		assertThat(result.targetSchemaVersion).isEqualTo(String.valueOf(LATEST_VERSION));
		assertThat(result.migrations).filteredOn(m -> m.version == null || m.version.isEmpty()).hasSize(REPEATABLE);
	}

	@AfterAll
	void dropSchema() throws SQLException {
		try (Connection admin = DriverManager.getConnection(url, user, password); Statement statement = admin.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
		}
	}

	@BeforeEach
	void open() throws SQLException {
		connection = DriverManager.getConnection(url, user, password);
		connection.setAutoCommit(false);
		try (Statement statement = connection.createStatement()) {
			statement.execute("SET search_path TO " + schema);
		}
	}

	@AfterEach
	void rollback() throws SQLException {
		connection.rollback();
		connection.close();
	}

	@Test
	void rerunAppliesNothing() {
		assertThat(flyway().migrate().migrationsExecuted).isZero();
		// applied() also lists Flyway's own schema-creation marker, so check the version instead.
		assertThat(flyway().info().current().getVersion().getVersion()).isEqualTo(Integer.toString(LATEST_VERSION));
		assertThat(flyway().info().pending()).isEmpty();
	}

	@Test
	void rejectsNegativeBalanceAndBlankNickname() throws SQLException {
		long userId = insertUser(0);
		assertRejected("UPDATE users SET chip_balance = -1 WHERE id = " + userId, "users_chip_balance_non_negative");
		assertRejected("INSERT INTO users (nickname, login_id, password_hash) VALUES ('   ', 'blank_nick', 'h')", "users_nickname_not_blank");
	}

	@Test
	void rejectsInvalidOrDuplicateLoginId() throws SQLException {
		insertUser(0, "taken_id");
		assertRejected(() -> insertUser(0, "taken_id"), "users_login_id_unique");
		assertRejected(() -> insertUser(0, "Upper_Case"), "users_login_id_format");
		assertRejected(() -> insertUser(0, "abc"), "users_login_id_format");
		assertRejected("INSERT INTO users (nickname, login_id, password_hash) VALUES ('tester', 'blank_hash', ' ')", "users_password_hash_not_blank");
	}

	@Test
	void withdrawnStatusRequiresWithdrawalTime() throws SQLException {
		long userId = insertUser(0);
		assertRejected("UPDATE users SET status = 'WITHDRAWN' WHERE id = " + userId, "users_withdrawn_at");
		assertRejected("UPDATE users SET withdrawn_at = now() WHERE id = " + userId, "users_withdrawn_at");
		assertRejected("UPDATE users SET status = 'DELETED', withdrawn_at = now() WHERE id = " + userId, "users_status");
		execute("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = now() WHERE id = " + userId);
	}

	@Test
	void rejectsDuplicateRequestIdPerUserOnly() throws SQLException {
		long first = insertUser(0);
		long second = insertUser(0);
		UUID requestId = UUID.randomUUID();
		insertRequest(first, requestId);
		insertRequest(second, requestId);
		assertRejected(() -> insertRequest(first, requestId), "action_requests_user_request");
		assertRejected("INSERT INTO action_requests (user_id, request_id, action_type, request_hash, response_body) "
				+ "VALUES (" + first + ", gen_random_uuid(), 'TOP_UP', 'NOT-A-HASH', '{}')", "action_requests_request_hash");
	}

	@Test
	void allowsOnlyOneInitialGrantPerUser() throws SQLException {
		long userId = insertUser(10_000);
		insertTransaction(userId, insertRequest(userId, UUID.randomUUID()), null, "INITIAL_GRANT", 10_000, 10_000);
		long again = insertRequest(userId, UUID.randomUUID());
		assertRejected(() -> insertTransaction(userId, again, null, "INITIAL_GRANT", 10_000, 20_000),
				"chip_transactions_single_initial_grant");
	}

	@Test
	void allowsOneDebitAndOneResolutionPerBet() throws SQLException {
		long userId = insertUser(10_000);
		long betId = insertBet(userId, 1_000);
		long start = insertRequest(userId, UUID.randomUUID());
		insertTransaction(userId, start, betId, "BET_DEBIT", -1_000, 9_000);
		insertTransaction(userId, start, betId, "SETTLEMENT", 2_000, 11_000);

		long retry = insertRequest(userId, UUID.randomUUID());
		assertRejected(() -> insertTransaction(userId, retry, betId, "BET_DEBIT", -1_000, 10_000),
				"chip_transactions_single_bet_debit");
		assertRejected(() -> insertTransaction(userId, retry, betId, "REFUND", 1_000, 12_000),
				"chip_transactions_single_bet_resolution");
		// 한 요청이 여러 베팅을 정산할 수는 있지만, bet_id 없는 같은 유형은 요청당 한 번이다.
		insertTransaction(userId, start, insertBet(userId, 100), "SETTLEMENT", 200, 11_200);
		long topUp = insertRequest(userId, UUID.randomUUID());
		insertTransaction(userId, topUp, null, "TOP_UP", 10_000, 21_200);
		assertRejected(() -> insertTransaction(userId, topUp, null, "TOP_UP", 10_000, 31_200),
				"chip_transactions_request_type_bet");
	}

	@Test
	void enforcesTransactionSignAndBetLink() throws SQLException {
		long userId = insertUser(10_000);
		long betId = insertBet(userId, 100);
		long request = insertRequest(userId, UUID.randomUUID());
		assertRejected(() -> insertTransaction(userId, request, betId, "BET_DEBIT", 100, 9_900), "chip_transactions_amount_sign");
		assertRejected(() -> insertTransaction(userId, request, null, "TOP_UP", 0, 10_000), "chip_transactions_amount_sign");
		assertRejected(() -> insertTransaction(userId, request, null, "SETTLEMENT", 200, 10_200), "chip_transactions_bet_required");
		assertRejected(() -> insertTransaction(userId, request, betId, "TOP_UP", 10_000, 20_000), "chip_transactions_bet_required");
		assertRejected(() -> insertTransaction(userId, request, null, "TOP_UP", 10_000, -1), "chip_transactions_balance_after_non_negative");
	}

	@Test
	void enforcesBaccaratStakeRulesAndOneBetPerRound() throws SQLException {
		long userId = insertUser(10_000);
		long playerId = insertPlayer(insertSession(), userId, 1);
		long roundId = insertRound(sessionOf(playerId));
		for (long invalid : new long[] { 0, 99, 150, 10_050 }) {
			assertRejected(() -> insertBet(roundId, playerId, invalid), "bets_stake_amount");
		}
		// 바카라는 최대가 없다(V27). 100칩 단위면 10,000칩을 넘어도 받는다.
		insertBet(roundId, playerId, 250_000);
		assertRejected(() -> insertBet(roundId, playerId, 100), "bets_round_player_target_active");
		assertRejected(() -> insertBet(roundId, playerId, "TIE", 100), "bets_baccarat_single_per_round");
		// 게임 종류와 대상의 일치(바카라 판에 블랙잭 대상 금지)는 서버 트랜잭션이 보장한다.
	}

	@Test
	void enforcesBetStatusConsistency() throws SQLException {
		long betId = insertBet(insertUser(10_000), 100);
		assertRejected("UPDATE bets SET status = 'SETTLED' WHERE id = " + betId, "bets_status_outcome");
		assertRejected("UPDATE bets SET status = 'SETTLED', outcome = 'VOID', payout_amount = 0, settled_at = now() WHERE id = " + betId,
				"bets_status_outcome");
		assertRejected("UPDATE bets SET status = 'REFUNDED', outcome = 'PUSH', payout_amount = 100, settled_at = now() WHERE id = " + betId,
				"bets_status_outcome");
		assertRejected("UPDATE bets SET status = 'SETTLED', outcome = 'WIN', payout_amount = -1, settled_at = now() WHERE id = " + betId,
				"bets_payout_non_negative");
		execute("UPDATE bets SET status = 'SETTLED', outcome = 'LOSE', payout_amount = 0, settled_at = now() WHERE id = " + betId);
	}

	@Test
	void enforcesSessionAndRoundTimestamps() throws SQLException {
		long sessionId = insertSession();
		assertRejected("UPDATE game_sessions SET status = 'CLOSED' WHERE id = " + sessionId, "game_sessions_closed_at");
		assertRejected("INSERT INTO game_sessions (game_type, status) VALUES ('POKER_DICE', 'OPEN')", "game_sessions_game_type");
		long roundId = insertRound(sessionId);
		assertRejected("UPDATE game_rounds SET status = 'SETTLED' WHERE id = " + roundId, "game_rounds_settled_at");
		assertRejected("UPDATE game_rounds SET settled_at = now() WHERE id = " + roundId, "game_rounds_settled_at");
		assertRejected("INSERT INTO game_rounds (session_id, round_no, rules_snapshot, status) VALUES (" + sessionId
				+ ", 1, '{}', 'IN_PROGRESS')", "game_rounds_session_round");
		execute("UPDATE game_rounds SET status = 'VOID', settled_at = now() WHERE id = " + roundId);
	}

	@Test
	void allowsOneActivePlayerPerSeatAndUser() throws SQLException {
		long sessionId = insertSession();
		long first = insertUser(0);
		long firstSeat = insertPlayer(sessionId, first, 1);
		assertRejected(() -> insertPlayer(sessionId, insertUser(0), 1), "session_players_active_seat");
		assertRejected(() -> insertPlayer(sessionId, first, 2), "session_players_active_user");
		assertRejected(() -> insertPlayer(sessionId, insertUser(0), 0), "session_players_seat_positive");
		execute("UPDATE session_players SET left_at = now() WHERE id = " + firstSeat);
		insertPlayer(sessionId, first, 1);
	}

	@Test
	void enforcesBaccaratResultShape() throws SQLException {
		long roundId = insertRound(insertSession());
		String twoCards = "'[{\"suit\":\"S\",\"rank\":\"A\"},{\"suit\":\"H\",\"rank\":\"9\"}]'";
		String oneCard = "'[{\"suit\":\"S\",\"rank\":\"A\"}]'";
		String fourCards = "'[1,2,3,4]'";
		String insert = "INSERT INTO baccarat_results (round_id, player_cards, banker_cards, player_score, banker_score, winner) VALUES (" + roundId + ", ";
		assertRejected(insert + oneCard + ", " + twoCards + ", 0, 0, 'TIE')", "baccarat_results_player_cards");
		assertRejected(insert + twoCards + ", " + fourCards + ", 0, 0, 'TIE')", "baccarat_results_banker_cards");
		assertRejected(insert + twoCards + ", " + twoCards + ", 10, 0, 'PLAYER')", "baccarat_results_player_score");
		assertRejected(insert + twoCards + ", " + twoCards + ", 0, 0, 'NONE')", "baccarat_results_winner");
		execute(insert + twoCards + ", " + twoCards + ", 0, 0, 'TIE')");
	}

	@Test
	void foreignKeysDoNotCascadeDeletes() throws SQLException {
		long userId = insertUser(10_000);
		insertTransaction(userId, insertRequest(userId, UUID.randomUUID()), null, "INITIAL_GRANT", 10_000, 10_000);
		// Several tables reference users; whichever FK PostgreSQL checks first must block the delete.
		assertRejected("DELETE FROM users WHERE id = " + userId, "violates foreign key constraint");
	}

	@Test
	void allowsOneBetPerBlackjackWagerWithHalfUnitInsurance() throws SQLException {
		long userId = insertUser(10_000);
		long playerId = insertPlayer(queryId("INSERT INTO game_sessions (game_type, status) VALUES ('BLACKJACK', 'OPEN') RETURNING id"), userId, 1);
		long roundId = insertRound(sessionOf(playerId));
		long hand = insertBet(roundId, playerId, "HAND_1", 300);
		insertBet(roundId, playerId, "HAND_2", 300);
		insertBet(roundId, playerId, "DOUBLE_1", 300);
		insertBet(roundId, playerId, "DOUBLE_2", 300);
		long insurance = insertBet(roundId, playerId, "INSURANCE", 150);
		assertRejected(() -> insertBet(roundId, playerId, "HAND_1", 300), "bets_round_player_target");
		assertRejected(() -> insertBet(roundId, playerId, "SURRENDER", 300), "bets_target");

		// 한 스탠드 요청이 본 손·보험을 각각 정산한다.
		long stand = insertRequest(userId, UUID.randomUUID());
		insertTransaction(userId, stand, hand, "SETTLEMENT", 600, 10_600);
		insertTransaction(userId, stand, insurance, "SETTLEMENT", 450, 11_050);
	}

	@Test
	void enforcesBlackjackStakeUnits() throws SQLException {
		long userId = insertUser(10_000);
		long playerId = insertPlayer(queryId("INSERT INTO game_sessions (game_type, status) VALUES ('BLACKJACK', 'OPEN') RETURNING id"), userId, 1);
		long roundId = insertRound(sessionOf(playerId));
		for (long invalid : new long[] { 0, 25, 75, 5_025 }) {
			assertRejected(() -> insertBet(roundId, playerId, "INSURANCE", invalid), "bets_stake_amount");
		}
		for (long invalid : new long[] { 50, 150, 10_150 }) {
			assertRejected(() -> insertBet(roundId, playerId, "HAND_1", invalid), "bets_stake_amount");
			assertRejected(() -> insertBet(roundId, playerId, "DOUBLE_1", invalid), "bets_stake_amount");
		}
		insertBet(roundId, playerId, "INSURANCE", 50);
		insertBet(roundId, playerId, "HAND_1", 100);
		// 최대 베팅은 없다(V28). 단위만 맞으면 10,000칩을 넘어도 받는다.
		long bigPlayer = insertPlayer(queryId("INSERT INTO game_sessions (game_type, status) VALUES ('BLACKJACK', 'OPEN') RETURNING id"), userId, 1);
		long bigRound = insertRound(sessionOf(bigPlayer));
		insertBet(bigRound, bigPlayer, "HAND_1", 250_000);
		insertBet(bigRound, bigPlayer, "INSURANCE", 125_000);
	}

	@Test
	void enforcesBlackjackRoundState() throws SQLException {
		long roundId = insertRound(insertSession());
		assertRejected("INSERT INTO blackjack_rounds (round_id, phase, state) VALUES (" + roundId + ", 'DEALER_TURN', '{}')",
				"blackjack_rounds_phase");
		assertRejected("INSERT INTO blackjack_rounds (round_id, phase, state) VALUES (" + roundId + ", 'SETTLED', '[]')",
				"blackjack_rounds_state_object");
		execute("INSERT INTO blackjack_rounds (round_id, phase, state) VALUES (" + roundId + ", 'PLAYER_TURN', '{}')");
		assertRejected("INSERT INTO blackjack_rounds (round_id, phase, state) VALUES (" + roundId + ", 'SETTLED', '{}')",
				"blackjack_rounds_pkey");
	}

	@Test
	void sevenPokerBetGrowsWithManyPotDebitsAndOneReturn() throws SQLException {
		long userId = insertUser(10_000);
		long playerId = insertPlayer(insertPokerRoom(userId), userId, 1);
		long roundId = insertRound(sessionOf(playerId));
		// 올인·수수료로 100 단위가 아니어도 되고 10,000을 넘을 수 있다.
		long bet = insertBet(roundId, playerId, "SEVEN_POKER", 12_345);
		assertRejected(() -> insertBet(roundId, playerId, "SEVEN_POKER", 100), "bets_round_player_target");
		assertRejected("UPDATE bets SET stake_amount = 99 WHERE id = " + bet, "bets_stake_amount");

		long ante = insertRequest(userId, UUID.randomUUID());
		long half = insertRequest(userId, UUID.randomUUID());
		insertTransaction(userId, ante, bet, "POT_DEBIT", -100, 9_900);
		insertTransaction(userId, half, bet, "POT_DEBIT", -300, 9_600);
		assertRejected(() -> insertTransaction(userId, half, bet, "POT_DEBIT", -300, 9_300),
				"chip_transactions_request_type_bet");
		assertRejected(() -> insertTransaction(userId, insertRequest(userId, UUID.randomUUID()), bet, "POT_DEBIT", 100,
				9_700), "chip_transactions_amount_sign");

		long settle = insertRequest(userId, UUID.randomUUID());
		insertTransaction(userId, settle, bet, "POT_RETURN", 200, 9_800);
		insertTransaction(userId, settle, bet, "SETTLEMENT", 380, 10_180);
		assertRejected(() -> insertTransaction(userId, insertRequest(userId, UUID.randomUUID()), bet, "POT_RETURN", 100,
				10_280), "chip_transactions_single_pot_return");
		assertRejected(() -> insertTransaction(userId, insertRequest(userId, UUID.randomUUID()), null, "POT_DEBIT", -100,
				10_080), "chip_transactions_bet_required");
	}

	@Test
	void enforcesSevenPokerRoomSeatAndRoundState() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('SEVEN_POKER', 'OPEN') RETURNING id");
		assertRejected("INSERT INTO seven_poker_rooms (session_id, name, host_user_id) VALUES (" + sessionId + ", '  ', "
				+ userId + ")", "seven_poker_rooms_name_not_blank");
		assertRejected("INSERT INTO game_sessions (game_type, status) VALUES ('POKER_DICE', 'OPEN')", "game_sessions_game_type");
		long playerId = insertPlayer(insertPokerRoom(userId), userId, 1);
		execute("INSERT INTO seven_poker_seats (session_player_id) VALUES (" + playerId + ")");
		assertThat(queryId("SELECT count(*) FROM seven_poker_seats WHERE NOT leave_after_hand AND away_since IS NULL"))
				.isEqualTo(1);

		long roundId = insertRound(sessionOf(playerId));
		assertRejected("INSERT INTO seven_poker_rounds (round_id, phase, state) VALUES (" + roundId + ", 'BETTING', '{}')",
				"seven_poker_rounds_deadline");
		assertRejected("INSERT INTO seven_poker_rounds (round_id, phase, state, deadline_at) VALUES (" + roundId
				+ ", 'SHOWDOWN', '{}', now())", "seven_poker_rounds_phase");
		assertRejected("INSERT INTO seven_poker_rounds (round_id, phase, state, deadline_at) VALUES (" + roundId
				+ ", 'CHOICE', '[]', now())", "seven_poker_rounds_state_object");
		execute("INSERT INTO seven_poker_rounds (round_id, phase, state, deadline_at) VALUES (" + roundId
				+ ", 'CHOICE', '{}', now())");
		assertRejected("UPDATE seven_poker_rounds SET phase = 'SETTLED' WHERE round_id = " + roundId,
				"seven_poker_rounds_deadline");
		execute("UPDATE seven_poker_rounds SET phase = 'SETTLED', deadline_at = NULL WHERE round_id = " + roundId);
	}

	@Test
	void enforcesSevenPokerPotShape() throws SQLException {
		long userId = insertUser(10_000);
		long playerId = insertPlayer(insertPokerRoom(userId), userId, 1);
		long roundId = insertRound(sessionOf(playerId));
		String insert = "INSERT INTO seven_poker_pots (round_id, pot_no, amount, fee, winner_player_id) VALUES (" + roundId + ", ";
		execute(insert + "1, 3000, 150, " + playerId + ")");
		assertRejected(insert + "1, 900, 45, " + playerId + ")", "seven_poker_pots_pkey");
		assertRejected(insert + "0, 900, 45, " + playerId + ")", "seven_poker_pots_pot_no_positive");
		assertRejected(insert + "2, 0, 0, " + playerId + ")", "seven_poker_pots_amount_positive");
		assertRejected(insert + "2, 900, 901, " + playerId + ")", "seven_poker_pots_fee_range");
		assertRejected(insert + "2, 900, -1, " + playerId + ")", "seven_poker_pots_fee_range");
	}

	@Test
	void slotBetFollowsBasicStakeRulesAndStoresOneResultPerRound() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('SLOT', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long roundId = insertRound(sessionId);
		insertBet(roundId, playerId, "SLOT", 10_000);
		assertRejected(() -> insertBet(insertRound2(sessionId), playerId, "SLOT", 150), "bets_stake_amount");

		String insert = "INSERT INTO slot_results (round_id, stops, reels, line_wins, total_multiplier) VALUES (" + roundId + ", ";
		String reels = "'[[\"BAR\",\"WILD\",\"CHERRY\"],[\"BAR\",\"WILD\",\"CHERRY\"],[\"BAR\",\"WILD\",\"CHERRY\"]]'";
		assertRejected(insert + "'[18, 18]', " + reels + ", '[]', 0)", "slot_results_stops");
		assertRejected(insert + "'[18, 18, 18]', '{}', '[]', 0)", "slot_results_reels");
		assertRejected(insert + "'[18, 18, 18]', " + reels + ", '{}', 0)", "slot_results_line_wins");
		assertRejected(insert + "'[18, 18, 18]', " + reels + ", '[]', -1)", "slot_results_total_multiplier");
		execute(insert + "'[18, 18, 18]', " + reels + ", '[{\"line\":\"MIDDLE\"}]', 245)");
		assertRejected(insert + "'[0, 0, 0]', " + reels + ", '[]', 0)", "slot_results_pkey");
	}

	@Test
	void rouletteBetIsOneTotalAndStoresOneResultPerRound() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('ROULETTE', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long roundId = insertRound(sessionId);
		insertBet(roundId, playerId, "ROULETTE", 10_000);
		long secondRound = insertRound2(sessionId);
		assertRejected(() -> insertBet(secondRound, playerId, "ROULETTE", 10_150), "bets_stake_amount");
		// 최대 베팅은 없다(V28).
		insertBet(secondRound, playerId, "ROULETTE", 250_000);

		String insert = "INSERT INTO roulette_results (round_id, winning_number, bets, total_payout) VALUES (" + roundId + ", ";
		String bets = "'[{\"spot\":\"RED\",\"amount\":10000,\"multiplier\":2,\"won\":true,\"payout\":20000}]'";
		assertRejected(insert + "37, " + bets + ", 0)", "roulette_results_winning_number");
		assertRejected(insert + "-1, " + bets + ", 0)", "roulette_results_winning_number");
		assertRejected(insert + "1, '[]', 0)", "roulette_results_bets");
		assertRejected(insert + "1, '{}', 0)", "roulette_results_bets");
		assertRejected(insert + "1, " + bets + ", -1)", "roulette_results_total_payout");
		execute(insert + "1, " + bets + ", 20000)");
		assertRejected(insert + "0, " + bets + ", 0)", "roulette_results_pkey");
	}

	@Test
	void sicBoBetsUseOneRowPerSpotAndStoreDice() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('SIC_BO', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long roundId = insertRound(sessionId);
		for (String target : new String[] { "SIC_BO_BIG", "SIC_BO_ANY_TRIPLE", "SIC_BO_TOTAL_4", "SIC_BO_TOTAL_17",
				"SIC_BO_SINGLE_6", "SIC_BO_DOUBLE_1", "SIC_BO_TRIPLE_3", "SIC_BO_PAIR_12", "SIC_BO_PAIR_56" }) {
			insertBet(roundId, playerId, target, 100);
		}
		for (String target : new String[] { "SIC_BO_TOTAL_3", "SIC_BO_TOTAL_18", "SIC_BO_SINGLE_7", "SIC_BO_PAIR_21",
				"SIC_BO_PAIR_11", "SIC_BO" }) {
			assertRejected(() -> insertBet(roundId, playerId, target, 100), "bets_target");
		}
		assertRejected(() -> insertBet(roundId, playerId, "SIC_BO_BIG", 100), "bets_round_player_target");
		assertRejected(() -> insertBet(roundId, playerId, "SIC_BO_SMALL", 150), "bets_stake_amount");

		String insert = "INSERT INTO sic_bo_results (round_id, die_1, die_2, die_3) VALUES (" + roundId + ", ";
		assertRejected(insert + "0, 1, 1)", "sic_bo_results_dice");
		assertRejected(insert + "1, 7, 1)", "sic_bo_results_dice");
		execute(insert + "6, 6, 6)");
		assertRejected(insert + "1, 2, 3)", "sic_bo_results_pkey");
	}

	@Test
	void dragonTigerBetsUseOneRowPerSpotAndStoreBothCards() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('DRAGON_TIGER', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long roundId = insertRound(sessionId);
		for (String target : new String[] { "DT_DRAGON", "DT_TIGER", "DT_TIE", "DT_SUITED_TIE" }) {
			insertBet(roundId, playerId, target, 100);
		}
		for (String target : new String[] { "DT_PLAYER", "DRAGON", "DT_" }) {
			assertRejected(() -> insertBet(roundId, playerId, target, 100), "bets_target");
		}
		assertRejected(() -> insertBet(roundId, playerId, "DT_DRAGON", 100), "bets_round_player_target");

		String insert = "INSERT INTO dragon_tiger_results (round_id, dragon_suit, dragon_rank, tiger_suit, tiger_rank, winner) VALUES ("
				+ roundId + ", ";
		assertRejected(insert + "'SPADES', 0, 'HEARTS', 5, 'TIGER')", "dragon_tiger_results_ranks");
		assertRejected(insert + "'SPADES', 14, 'HEARTS', 5, 'DRAGON')", "dragon_tiger_results_ranks");
		assertRejected(insert + "'STARS', 3, 'HEARTS', 5, 'TIGER')", "dragon_tiger_results_suits");
		assertRejected(insert + "'SPADES', 3, 'HEARTS', 5, 'DRAGON')", "dragon_tiger_results_winner");
		assertRejected(insert + "'SPADES', 5, 'HEARTS', 5, 'TIGER')", "dragon_tiger_results_winner");
		execute(insert + "'SPADES', 13, 'HEARTS', 1, 'DRAGON')");
		assertRejected(insert + "'SPADES', 2, 'HEARTS', 2, 'TIE')", "dragon_tiger_results_pkey");
	}

	@Test
	void raccoonHuntBetIsOneRowPerCaveAndStoresEntryAndExitCaves() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('RACCOON_HUNT', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long roundId = insertRound(sessionId);
		insertBet(roundId, playerId, "RH_CAVE_2", 100);
		for (String target : new String[] { "RH_CAVE_0", "RH_CAVE_4", "RH_CAVE" }) {
			assertRejected(() -> insertBet(roundId, playerId, target, 100), "bets_target");
		}

		String insert = "INSERT INTO raccoon_hunt_results (round_id, entry_cave, exit_cave) VALUES (" + roundId + ", ";
		assertRejected(insert + "0, 1)", "raccoon_hunt_results_caves");
		assertRejected(insert + "1, 4)", "raccoon_hunt_results_caves");
		execute(insert + "3, 1)");
		assertRejected(insert + "2, 2)", "raccoon_hunt_results_pkey");
	}

	@Test
	void videoPokerBetIsOneRowAndStoresServerState() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('VIDEO_POKER', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long roundId = insertRound(sessionId);
		insertBet(roundId, playerId, "VIDEO_POKER", 10_000);
		assertRejected(() -> insertBet(insertRound2(sessionId), playerId, "VIDEO_POKER", 150), "bets_stake_amount");

		String insert = "INSERT INTO video_poker_rounds (round_id, phase, state) VALUES (" + roundId + ", ";
		assertRejected(insert + "'DRAWING', '{}')", "video_poker_rounds_phase");
		assertRejected(insert + "'DEALT', '[]')", "video_poker_rounds_state_object");
		execute(insert + "'DEALT', '{\"stake\":10000}')");
		assertRejected(insert + "'SETTLED', '{}')", "video_poker_rounds_pkey");
	}

	@Test
	void ultimateHoldemBetsUseOneRowPerSpotAndStoreServerState() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('ULTIMATE_HOLDEM', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long roundId = insertRound(sessionId);
		for (String target : new String[] { "UTH_ANTE", "UTH_BLIND", "UTH_PLAY", "UTH_TRIPS" }) {
			insertBet(roundId, playerId, target, 100);
		}
		assertRejected(() -> insertBet(roundId, playerId, "UTH_RAISE", 100), "bets_target");
		assertRejected(() -> insertBet(roundId, playerId, "UTH_ANTE", 100), "bets_round_player_target");

		String insert = "INSERT INTO ultimate_holdem_rounds (round_id, phase, state) VALUES (" + roundId + ", ";
		assertRejected(insert + "'TURN', '{}')", "ultimate_holdem_rounds_phase");
		assertRejected(insert + "'PREFLOP', '[]')", "ultimate_holdem_rounds_state_object");
		execute(insert + "'PREFLOP', '{\"ante\":100}')");
		assertRejected(insert + "'SETTLED', '{}')", "ultimate_holdem_rounds_pkey");
	}

	@Test
	void holdemBetStartsAtZeroAndPotsCanBeSplit() throws SQLException {
		long userId = insertUser(10_000);
		long other = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('HOLDEM', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long otherId = insertPlayer(sessionId, other, 2);
		long roundId = insertRound(sessionId);
		insertBet(roundId, playerId, "HOLDEM", 0);
		insertBet(roundId, otherId, "HOLDEM", 50);
		assertRejected(() -> insertBet(insertRound2(sessionId), playerId, "HOLDEM", -50), "bets_stake_amount");

		String round = "INSERT INTO holdem_rounds (round_id, phase, state, deadline_at) VALUES (" + roundId + ", ";
		assertRejected(round + "'CHOICE', '{}', now())", "holdem_rounds_phase");
		assertRejected(round + "'SETTLED', '{}', now())", "holdem_rounds_deadline");
		execute(round + "'BETTING', '{}', now())");

		execute("INSERT INTO holdem_pots (round_id, pot_no, amount, fee) VALUES (" + roundId + ", 1, 200, 10)");
		assertRejected("INSERT INTO holdem_pots (round_id, pot_no, amount, fee) VALUES (" + roundId + ", 2, 100, 200)",
				"holdem_pots_fee_range");
		execute("INSERT INTO holdem_pot_winners (round_id, pot_no, session_player_id, share) VALUES (" + roundId + ", 1, "
				+ playerId + ", 95)");
		execute("INSERT INTO holdem_pot_winners (round_id, pot_no, session_player_id, share) VALUES (" + roundId + ", 1, "
				+ otherId + ", 95)");
		assertRejected("INSERT INTO holdem_pot_winners (round_id, pot_no, session_player_id, share) VALUES (" + roundId
				+ ", 1, " + otherId + ", 1)", "holdem_pot_winners_pkey");
	}

	@Test
	void hiLoPotsRecordHighAndLowShares() throws SQLException {
		long userId = insertUser(10_000);
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('HILO', 'OPEN') RETURNING id");
		long playerId = insertPlayer(sessionId, userId, 1);
		long roundId = insertRound(sessionId);
		insertBet(roundId, playerId, "HILO", 100);
		assertRejected(() -> insertBet(insertRound2(sessionId), playerId, "HILO", 50), "bets_stake_amount");

		String round = "INSERT INTO hilo_rounds (round_id, phase, state, deadline_at) VALUES (" + roundId + ", ";
		assertRejected(round + "'SHOWDOWN', '{}', now())", "hilo_rounds_phase");
		execute(round + "'DECLARE', '{}', now())");
		execute("INSERT INTO hilo_pots (round_id, pot_no, amount, fee) VALUES (" + roundId + ", 1, 200, 10)");
		String winner = "INSERT INTO hilo_pot_winners (round_id, pot_no, session_player_id, side, share) VALUES (" + roundId
				+ ", 1, " + playerId + ", ";
		execute(winner + "'HIGH', 95)");
		execute(winner + "'LOW', 95)");
		assertRejected(winner + "'SWING', 1)", "hilo_pot_winners_side");
	}

	// Fixtures

	private long insertRound2(long sessionId) throws SQLException {
		return queryId("INSERT INTO game_rounds (session_id, round_no, status, rules_snapshot) VALUES (" + sessionId
				+ ", 2, 'IN_PROGRESS', '{\"game\":\"SLOT\",\"rulesVersion\":1}') RETURNING id");
	}

	private long insertPokerRoom(long hostUserId) throws SQLException {
		long sessionId = queryId("INSERT INTO game_sessions (game_type, status) VALUES ('SEVEN_POKER', 'OPEN') RETURNING id");
		execute("INSERT INTO seven_poker_rooms (session_id, name, host_user_id) VALUES (" + sessionId + ", '초보방', "
				+ hostUserId + ")");
		return sessionId;
	}

	private long insertUser(long balance) throws SQLException {
		return insertUser(balance, "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
	}

	private long insertUser(long balance, String loginId) throws SQLException {
		return queryId("INSERT INTO users (nickname, chip_balance, login_id, password_hash) VALUES ('tester', " + balance + ", '" + loginId
				+ "', '{bcrypt}test') RETURNING id");
	}

	private long insertSession() throws SQLException {
		return queryId("INSERT INTO game_sessions (game_type, status) VALUES ('BACCARAT', 'OPEN') RETURNING id");
	}

	private long insertPlayer(long sessionId, long userId, int seat) throws SQLException {
		return queryId("INSERT INTO session_players (session_id, user_id, seat_no) VALUES (" + sessionId + ", " + userId + ", " + seat + ") RETURNING id");
	}

	private long sessionOf(long playerId) throws SQLException {
		return queryId("SELECT session_id FROM session_players WHERE id = " + playerId);
	}

	private long insertRound(long sessionId) throws SQLException {
		return queryId("INSERT INTO game_rounds (session_id, round_no, status, rules_snapshot) VALUES (" + sessionId
				+ ", 1, 'IN_PROGRESS', '{\"game\":\"BACCARAT\",\"rulesVersion\":1}') RETURNING id");
	}

	private long insertBet(long roundId, long playerId, long stake) throws SQLException {
		return insertBet(roundId, playerId, "BANKER", stake);
	}

	private long insertBet(long roundId, long playerId, String target, long stake) throws SQLException {
		return queryId("INSERT INTO bets (round_id, session_player_id, target, stake_amount, status) VALUES (" + roundId + ", " + playerId + ", '"
				+ target + "', " + stake + ", 'ACCEPTED') RETURNING id");
	}

	/** New session, seat and round for the user, then one accepted bet. */
	private long insertBet(long userId, long stake) throws SQLException {
		long playerId = insertPlayer(insertSession(), userId, 1);
		return insertBet(insertRound(sessionOf(playerId)), playerId, stake);
	}

	private long insertRequest(long userId, UUID requestId) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement("INSERT INTO action_requests (user_id, request_id, action_type, request_hash, response_body) "
				+ "VALUES (?, ?, 'BACCARAT_START', repeat('a', 64), '{}') RETURNING id")) {
			statement.setLong(1, userId);
			statement.setObject(2, requestId);
			return single(statement);
		}
	}

	private long insertTransaction(long userId, long requestId, Long betId, String type, long amount, long balanceAfter) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement("INSERT INTO chip_transactions (user_id, action_request_id, bet_id, type, amount, balance_after) "
				+ "VALUES (?, ?, ?, ?, ?, ?) RETURNING id")) {
			statement.setLong(1, userId);
			statement.setLong(2, requestId);
			statement.setObject(3, betId);
			statement.setString(4, type);
			statement.setLong(5, amount);
			statement.setLong(6, balanceAfter);
			return single(statement);
		}
	}

	private long queryId(String sql) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(sql)) {
			return single(statement);
		}
	}

	private static long single(PreparedStatement statement) throws SQLException {
		try (ResultSet result = statement.executeQuery()) {
			assertThat(result.next()).isTrue();
			return result.getLong(1);
		}
	}

	private void execute(String sql) throws SQLException {
		try (Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	// A failed statement aborts the transaction, so each rejection is isolated in a savepoint.

	@FunctionalInterface
	private interface SqlAction {
		void run() throws SQLException;
	}

	private void assertRejected(String sql, String constraint) throws SQLException {
		assertRejected(() -> execute(sql), constraint);
	}

	private void assertRejected(SqlAction action, String constraint) throws SQLException {
		Savepoint savepoint = connection.setSavepoint();
		try {
			assertThatThrownBy(action::run)
					.isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).startsWith("23"))
					.hasMessageContaining(constraint);
		} finally {
			connection.rollback(savepoint);
		}
	}

}
