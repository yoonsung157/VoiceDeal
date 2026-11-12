package com.voicedeal.holdem;

import static com.voicedeal.poker.TestCards.cards;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.voicedeal.card.Card;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.holdem.HoldemService.ActionRequest;
import com.voicedeal.poker.PokerRoomService.CreateRoomRequest;
import com.voicedeal.holdem.HoldemService.HandView;
import com.voicedeal.holdem.HoldemService.PlayerView;
import com.voicedeal.poker.PokerRoomService.RoomRequest;
import com.voicedeal.holdem.HoldemService.RoomView;
import com.voicedeal.sevenpoker.SevenPokerService;
import com.voicedeal.ultimateholdem.UltimateHoldemService;
import com.voicedeal.user.UserService;

/**
 * 홀덤 방·판·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다. 시간 처리는 스케줄러 대신 직접 부른다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class HoldemIntegrationTest {

	private static final String SCHEMA = "vd_he_" + UUID.randomUUID().toString().replace("-", "");
	/** 둘이서(방장 = 버튼·스몰 블라인드): 방장 AS AH, 손님 KD KC, 보드 2C 7D 9H 3S 4D(방장 에이스 원페어 승). */
	private static final String ACES = "AS KD AH KC 2C 7D 9H 3S 4D";

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		String url = System.getenv("TEST_DB_URL");
		registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
		registry.add("spring.datasource.username", () -> System.getenv("TEST_DB_USER"));
		registry.add("spring.datasource.password", () -> System.getenv("TEST_DB_PASSWORD"));
		registry.add("spring.flyway.schemas", () -> SCHEMA);
		registry.add("voicedeal.seven-poker.scheduler", () -> "false");
		registry.add("voicedeal.holdem.scheduler", () -> "false");
	}

	@AfterAll
	static void dropSchema() throws SQLException {
		try (Connection admin = DriverManager.getConnection(System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USER"),
				System.getenv("TEST_DB_PASSWORD")); Statement statement = admin.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		}
	}

	/** 다음 판의 앞쪽 카드 순서. 뒤에는 앞쪽에 없는 카드를 실제 셔플 순서로 붙인다. */
	static class ScriptedDecks extends HoldemDeckFactory {

		final Deque<List<Card>> next = new ArrayDeque<>();

		@Override
		public synchronized List<Card> newDeck() {
			List<Card> deck = new ArrayList<>();
			List<Card> scripted = next.poll();
			if (scripted != null) {
				deck.addAll(scripted);
			}
			for (Card card : super.newDeck()) {
				if (!deck.contains(card)) {
					deck.add(card);
				}
			}
			return deck;
		}
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		ScriptedDecks scriptedDecks() {
			return new ScriptedDecks();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	UserService users;

	@Autowired
	HoldemService holdem;

	@Autowired
	SevenPokerService sevenPoker;

	@Autowired
	UltimateHoldemService ultimate;

	@Autowired
	ScriptedDecks decks;

	@BeforeEach
	void clearScript() {
		decks.next.clear();
	}

	@Test
	void startPostsBlindsAndShowsOnlyMyHoleCards() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest, ACES);

		HandView hand = holdem.room(host, roomId).hand();
		assertThat(hand.phase()).isEqualTo(HoldemRound.Phase.BETTING);
		assertThat(hand.buttonSeatNo()).isEqualTo(1);
		assertThat(hand.smallBlindSeatNo()).isEqualTo(1);
		assertThat(hand.bigBlindSeatNo()).isEqualTo(2);
		assertThat(hand.actorSeatNo()).isEqualTo(1);
		assertThat(hand.pot()).isEqualTo(150);
		assertThat(hand.board()).isEmpty();
		assertThat(hand.deadlineAt()).isNotNull();
		assertThat(hand.myActions()).containsEntry(HoldemAction.CALL, 50L);
		assertThat(hand.minRaiseTo()).isEqualTo(200);
		assertThat(balance(host)).isEqualTo(9_950);
		assertThat(balance(guest)).isEqualTo(9_900);
		assertThat(transactionRows(guest)).containsExactly("POT_DEBIT:-100:9900");
		assertThat(betRows(host)).containsExactly("HOLDEM:50:ACCEPTED");

		HandView seenByGuest = holdem.room(guest, roomId).hand();
		assertThat(player(seenByGuest, 2).holeCards()).isEqualTo(cards("KD KC"));
		assertThat(player(seenByGuest, 1).holeCards()).isEmpty();
		assertThat(seenByGuest.myActions()).isEmpty();
	}

	@Test
	void checkDownPaysTheBestHandMinusFeeAndRecordsPot() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest, ACES);
		act(host, roomId, HoldemAction.CALL);
		RoomView view = playOut(roomId, host, guest, HoldemAction.CHECK);

		HandView hand = view.hand();
		assertThat(hand.phase()).isEqualTo(HoldemRound.Phase.SETTLED);
		assertThat(hand.showdown()).isTrue();
		assertThat(hand.board()).isEqualTo(cards("2C 7D 9H 3S 4D"));
		assertThat(player(hand, 2).holeCards()).isEqualTo(cards("KD KC"));
		assertThat(player(hand, 1).handName()).isEqualTo("원페어");
		assertThat(hand.pots()).hasSize(1);
		assertThat(hand.pots().get(0).winnerSeatNos()).containsExactly(1);
		assertThat(balance(host)).isEqualTo(10_000 - 100 + 190);
		assertThat(balance(guest)).isEqualTo(9_900);
		assertThat(betRows(host)).containsExactly("HOLDEM:100:SETTLED:WIN:190");
		assertThat(betRows(guest)).containsExactly("HOLDEM:100:SETTLED:LOSE:0");
		assertThat(count("SELECT fee FROM holdem_pots WHERE round_id = ?", hand.roundId())).isEqualTo(10);
		assertThat(view.nextHandAt()).isNotNull();
	}

	@Test
	void tiedHandsSplitThePot() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest, "2C 3D 4C 5D AS KS QS JS 10S");
		act(host, roomId, HoldemAction.CALL);
		HandView hand = playOut(roomId, host, guest, HoldemAction.CHECK).hand();

		assertThat(hand.pots().get(0).winnerSeatNos()).containsExactlyInAnyOrder(1, 2);
		assertThat(hand.pots().get(0).shares()).containsExactly(95L, 95L);
		assertThat(balance(host)).isEqualTo(9_995);
		assertThat(balance(guest)).isEqualTo(9_995);
		assertThat(count("SELECT count(*) FROM holdem_pot_winners WHERE round_id = ?", hand.roundId())).isEqualTo(2);
	}

	@Test
	void raiseThenFoldReturnsUncalledChipsAndButtonMovesNextHand() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest, ACES);
		HandView hand = holdem.room(host, roomId).hand();
		holdem.act(host, hand.roundId(), new ActionRequest(UUID.randomUUID(), HoldemAction.RAISE, 300L, hand.version()));
		RoomView view = act(guest, roomId, HoldemAction.FOLD);

		assertThat(view.hand().showdown()).isFalse();
		assertThat(player(view.hand(), 1).holeCards()).isEmpty();
		// 방장이 낸 300 중 손님 100을 넘는 200은 돌려받고, 팟 200에서 수수료 10.
		assertThat(transactionRows(host)).containsExactly("POT_DEBIT:-50:9950", "POT_DEBIT:-250:9700",
				"POT_RETURN:200:9900", "SETTLEMENT:190:10090");
		assertThat(balance(guest)).isEqualTo(9_900);

		dueNextHand(roomId);
		decks.next.add(cards(ACES));
		holdem.startDueHand(roomId);
		HandView next = holdem.room(host, roomId).hand();
		assertThat(next.roundNo()).isEqualTo(2);
		assertThat(next.buttonSeatNo()).isEqualTo(2);
		assertThat(next.smallBlindSeatNo()).isEqualTo(2);
		assertThat(balance(guest)).isEqualTo(9_850);
	}

	@Test
	void allInShowdownSplitsMainAndSidePots() {
		long host = newUser();
		long guest = newUser();
		long third = newUser();
		long roomId = create(host);
		join(guest, roomId);
		join(third, roomId);
		setBalance(guest, 2_000);
		// 버튼 방장(1), SB 손님(2), BB 셋째(3). 홀 카드는 SB부터: 손님 KD, 셋째 2C, 방장 AS, 손님 KC, 셋째 3D, 방장 AH.
		decks.next.add(cards("KD 2C AS KC 3D AH 7S 8S 9D JC QD"));
		holdem.start(host, roomId, new RoomRequest(UUID.randomUUID()));
		act(host, roomId, HoldemAction.ALL_IN);
		act(guest, roomId, HoldemAction.CALL);
		RoomView view = act(third, roomId, HoldemAction.CALL);

		HandView hand = view.hand();
		assertThat(hand.phase()).isEqualTo(HoldemRound.Phase.SETTLED);
		assertThat(hand.board()).hasSize(5);
		assertThat(hand.pots()).hasSize(2);
		// 메인 팟 6,000(2,000씩) 수수료 300은 에이스 원페어 방장, 사이드 팟 16,000 수수료 800도 방장.
		assertThat(hand.pots().get(0).amount()).isEqualTo(6_000);
		assertThat(hand.pots().get(0).winnerSeatNos()).containsExactly(1);
		assertThat(balance(guest)).isZero();
		assertThat(balance(host) + balance(guest) + balance(third)).isEqualTo(22_000 - 300 - 800);
	}

	@Test
	void timeoutFoldsAndMarksAwayAndLeaveFoldsOnTurn() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest, ACES);
		long roundId = holdem.room(host, roomId).hand().roundId();
		expire(roundId);
		holdem.timeoutRound(roundId);
		RoomView afterTimeout = holdem.room(guest, roomId);
		assertThat(afterTimeout.hand().phase()).isEqualTo(HoldemRound.Phase.SETTLED);
		assertThat(player(afterTimeout.hand(), 1).folded()).isTrue();
		assertThat(seat(afterTimeout, 1).away()).isTrue();

		// 돌아와 조회하면 자리 비움이 풀린다. 다음 판에서 손님 차례(버튼·SB)에 나가면 바로 폴드된다.
		holdem.room(host, roomId);
		dueNextHand(roomId);
		decks.next.add(cards(ACES));
		holdem.startDueHand(roomId);
		RoomView left = holdem.leave(guest, roomId, new RoomRequest(UUID.randomUUID()));
		assertThat(left.hand().phase()).isEqualTo(HoldemRound.Phase.SETTLED);
		assertThat(player(left.hand(), 2).folded()).isTrue();
		assertThat(left.seats()).extracting("seatNo").containsExactly(1);
	}

	@Test
	void foldedPlayerWhoLeavesKeepsSeatUntilHandSettles() {
		long host = newUser();
		long second = newUser();
		long third = newUser();
		long roomId = create(host);
		join(second, roomId);
		join(third, roomId);
		holdem.start(host, roomId, new RoomRequest(UUID.randomUUID()));

		// 처음 차례인 사람이 폴드하고 나가기를 눌러도, 판이 끝날 때까지는 자리에 남아 다른 게임을 시작할 수 없다.
		RoomView before = holdem.room(host, roomId);
		long folder = seat(before, before.hand().actorSeatNo()).userId();
		act(folder, roomId, HoldemAction.FOLD);
		RoomView left = holdem.leave(folder, roomId, new RoomRequest(UUID.randomUUID()));
		assertThat(left.mySeatNo()).isNotNull();
		assertCode(() -> ultimate.deal(folder, new UltimateHoldemService.DealRequest(UUID.randomUUID(), 100L, 0L, 0)),
				"SEATED_IN_HOLDEM");

		RoomView view = holdem.room(host, roomId);
		while (view.hand().phase() == HoldemRound.Phase.BETTING) {
			long actor = seat(view, view.hand().actorSeatNo()).userId();
			view = actAny(actor, roomId, HoldemAction.CHECK, HoldemAction.CALL);
		}
		assertThat(view.seats()).extracting(HoldemService.SeatView::userId).doesNotContain(folder);
		ultimate.deal(folder, new UltimateHoldemService.DealRequest(UUID.randomUUID(), 100L, 0L, 0));
	}

	@Test
	void seatedPlayersCannotSitElsewhereOrStartOtherGames() {
		long host = newUser();
		long roomId = create(host);
		assertCode(() -> sevenPoker.createRoom(host, new SevenPokerService.CreateRoomRequest(UUID.randomUUID(), "다른 방")),
				"ALREADY_SEATED");
		assertCode(() -> holdem.createRoom(host, new CreateRoomRequest(UUID.randomUUID(), "또 다른 방")), "ALREADY_SEATED");
		assertCode(() -> ultimate.deal(host, new UltimateHoldemService.DealRequest(UUID.randomUUID(), 100L, 0L, 0)),
				"SEATED_IN_HOLDEM");

		long poor = newUser();
		setBalance(poor, 1_999);
		assertCode(() -> join(poor, roomId), "INSUFFICIENT_BALANCE");
		assertCode(() -> holdem.start(host, roomId, new RoomRequest(UUID.randomUUID())), "NOT_ENOUGH_PLAYERS");
	}

	@Test
	void actionRulesAndHttp() throws Exception {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest, ACES);
		HandView hand = holdem.room(host, roomId).hand();
		assertCode(() -> holdem.act(host, hand.roundId(), new ActionRequest(UUID.randomUUID(), HoldemAction.RAISE, 150L,
				hand.version())), "INVALID_RAISE");
		assertCode(() -> holdem.act(host, hand.roundId(), new ActionRequest(UUID.randomUUID(), HoldemAction.CALL, null,
				hand.version() + 1)), "STALE_STATE");
		assertCode(() -> holdem.act(guest, hand.roundId(), new ActionRequest(UUID.randomUUID(), HoldemAction.CALL, null,
				hand.version())), "ACTION_NOT_ALLOWED");

		UUID requestId = UUID.randomUUID();
		String body = "{\"requestId\":\"" + requestId + "\",\"action\":\"CALL\",\"expectedVersion\":" + hand.version() + "}";
		String first = mvc.perform(post("/api/holdem/rounds/" + hand.roundId() + "/actions")
				.header(DevHeaderAuthenticationFilter.HEADER, host).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String second = mvc.perform(post("/api/holdem/rounds/" + hand.roundId() + "/actions")
				.header(DevHeaderAuthenticationFilter.HEADER, host).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(second).isEqualTo(first);
		assertThat(balance(host)).isEqualTo(9_900);

		mvc.perform(get("/api/holdem/rooms").header(DevHeaderAuthenticationFilter.HEADER, guest))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.myRoomId").value(roomId));
		mvc.perform(get("/api/holdem/rooms/" + roomId).header(DevHeaderAuthenticationFilter.HEADER, guest))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.hand.players[0].holeCards.length()").value(0))
				.andExpect(jsonPath("$.hand.deck").doesNotExist());
		mvc.perform(post("/api/holdem/rooms").contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"name\":\"x\"}"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void roomIdleWithoutAnyHandIsClosedAndFreesEveryone() {
		long host = newUser();
		long guest = newUser();
		long roomId = create(host);
		join(guest, roomId);
		holdem.closeIdleRoom(roomId);
		assertThat(holdem.rooms(host).myRoomId()).isEqualTo(roomId);

		jdbc.sql("UPDATE holdem_rooms SET last_activity_at = now() - make_interval(mins => :m) WHERE session_id = :id")
				.param("m", com.voicedeal.sevenpoker.SevenPokerRules.IDLE_ROOM_MINUTES + 1).param("id", roomId).update();
		holdem.closeIdleRoom(roomId);
		assertThat(holdem.rooms(host).myRoomId()).isNull();
		assertThat(holdem.rooms(guest).myRoomId()).isNull();
	}

	// --- 도우미 ---

	private long newUser() {
		return users.create("홀덤").userId();
	}

	private long create(long host) {
		return holdem.createRoom(host, new CreateRoomRequest(UUID.randomUUID(), "초보방")).roomId();
	}

	private RoomView join(long userId, long roomId) {
		return holdem.join(userId, roomId, new RoomRequest(UUID.randomUUID()));
	}

	private long startedRoom(long host, long guest, String deck) {
		long roomId = create(host);
		join(guest, roomId);
		decks.next.add(cards(deck));
		holdem.start(host, roomId, new RoomRequest(UUID.randomUUID()));
		return roomId;
	}

	private RoomView act(long userId, long roomId, HoldemAction action) {
		HandView hand = holdem.room(userId, roomId).hand();
		return holdem.act(userId, hand.roundId(), new ActionRequest(UUID.randomUUID(), action, null, hand.version()));
	}

	/** 판이 끝날 때까지 차례가 된 사람이 같은 행동을 한다. */
	private RoomView playOut(long roomId, long host, long guest, HoldemAction action) {
		RoomView view = holdem.room(host, roomId);
		while (view.hand().phase() == HoldemRound.Phase.BETTING) {
			view = act(view.hand().actorSeatNo() == 1 ? host : guest, roomId, action);
		}
		return view;
	}

	/** 차례인 사람이 앞에서부터 할 수 있는 첫 행동을 한다. */
	private RoomView actAny(long userId, long roomId, HoldemAction... actions) {
		for (HoldemAction action : actions) {
			try {
				return act(userId, roomId, action);
			}
			catch (ApiException e) {
				// 이 행동이 지금 안 되면 다음 행동을 해 본다
			}
		}
		throw new AssertionError("no action allowed");
	}

	private static PlayerView player(HandView hand, int seatNo) {
		return hand.players().stream().filter(p -> p.seatNo() == seatNo).findFirst().orElseThrow();
	}

	private static HoldemService.SeatView seat(RoomView room, int seatNo) {
		return room.seats().stream().filter(s -> s.seatNo() == seatNo).findFirst().orElseThrow();
	}

	private void expire(long roundId) {
		jdbc.sql("UPDATE holdem_rounds SET deadline_at = now() - interval '1 second' WHERE round_id = ?")
				.param(roundId).update();
	}

	private void dueNextHand(long roomId) {
		jdbc.sql("UPDATE holdem_rooms SET next_hand_at = now() - interval '1 second' WHERE session_id = ?")
				.param(roomId).update();
	}

	private List<String> betRows(long userId) {
		return jdbc.sql("""
				SELECT b.target || ':' || b.stake_amount || ':' || b.status
					|| COALESCE(':' || b.outcome || ':' || b.payout_amount, '')
				FROM bets b JOIN session_players sp ON sp.id = b.session_player_id
				WHERE sp.user_id = ? ORDER BY b.id
				""").param(userId).query(String.class).list();
	}

	private List<String> transactionRows(long userId) {
		return jdbc.sql("""
				SELECT type || ':' || amount || ':' || balance_after FROM chip_transactions
				WHERE user_id = ? AND bet_id IS NOT NULL ORDER BY id
				""").param(userId).query(String.class).list();
	}

	private static void assertCode(Runnable action, String code) {
		assertThatThrownBy(action::run)
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(code));
	}

	private long balance(long userId) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = ?").param(userId).query(Long.class).single();
	}

	private void setBalance(long userId, long balance) {
		jdbc.sql("UPDATE users SET chip_balance = ? WHERE id = ?").param(balance).param(userId).update();
	}

	private long count(String sql, long id) {
		return jdbc.sql(sql).param(id).query(Long.class).single();
	}
}
