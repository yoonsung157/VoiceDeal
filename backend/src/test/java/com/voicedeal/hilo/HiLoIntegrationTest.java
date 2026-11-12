package com.voicedeal.hilo;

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
import com.voicedeal.sevenpoker.StudPokerService.ActionRequest;
import com.voicedeal.sevenpoker.StudPokerService.ChoiceRequest;
import com.voicedeal.poker.PokerRoomService.CreateRoomRequest;
import com.voicedeal.hilo.HiLoService.DeclareRequest;
import com.voicedeal.hilo.HiLoService.HandView;
import com.voicedeal.hilo.HiLoService.PlayerView;
import com.voicedeal.poker.PokerRoomService.RoomRequest;
import com.voicedeal.hilo.HiLoService.RoomView;
import com.voicedeal.holdem.HoldemService;
import com.voicedeal.sevenpoker.SevenPokerAction;
import com.voicedeal.user.UserService;

/**
 * 하이로우 방·판·선언·칩 트랜잭션을 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * scripts/local-db.ps1 test-db, test-env 후 실행하며 TEST_DB_URL이 없으면 건너뛴다. 시간 처리는 스케줄러 대신 직접 부른다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class HiLoIntegrationTest {

	private static final String SCHEMA = "vd_hl_" + UUID.randomUUID().toString().replace("-", "");

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		String url = System.getenv("TEST_DB_URL");
		registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
		registry.add("spring.datasource.username", () -> System.getenv("TEST_DB_USER"));
		registry.add("spring.datasource.password", () -> System.getenv("TEST_DB_PASSWORD"));
		registry.add("spring.flyway.schemas", () -> SCHEMA);
		registry.add("voicedeal.seven-poker.scheduler", () -> "false");
		registry.add("voicedeal.holdem.scheduler", () -> "false");
		registry.add("voicedeal.hilo.scheduler", () -> "false");
	}

	@AfterAll
	static void dropSchema() throws SQLException {
		try (Connection admin = DriverManager.getConnection(System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USER"),
				System.getenv("TEST_DB_PASSWORD")); Statement statement = admin.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		}
	}

	static class ScriptedDecks extends HiLoDeckFactory {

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
	HiLoService hilo;

	@Autowired
	HoldemService holdem;

	@Autowired
	ScriptedDecks decks;

	@BeforeEach
	void clearScript() {
		decks.next.clear();
	}

	@Test
	void checkDownDeclareHighAndLowSplitsThePot() {
		long host = newUser();
		long guest = newUser();
		long roomId = toDeclare(host, guest);

		HandView declaring = hilo.room(host, roomId).hand();
		assertThat(declaring.phase()).isEqualTo(HiLoRound.Phase.DECLARE);
		assertThat(declaring.deadlineAt()).isNotNull();
		assertThat(player(declaring, 2).lowName()).isNull();
		RoomView mine = declare(host, roomId, Declaration.HIGH);
		assertThat(player(mine.hand(), 1).declaration()).isEqualTo(Declaration.HIGH);
		// 상대는 내가 선언했다는 것만 알고 무엇인지는 모른다.
		HandView seenByGuest = hilo.room(guest, roomId).hand();
		assertThat(player(seenByGuest, 1).declared()).isTrue();
		assertThat(player(seenByGuest, 1).declaration()).isNull();
		assertThat(player(seenByGuest, 2).lowName()).isEqualTo("6 로우");

		HandView settled = declare(guest, roomId, Declaration.LOW).hand();
		assertThat(settled.phase()).isEqualTo(HiLoRound.Phase.SETTLED);
		assertThat(settled.pots().get(0).shares()).extracting("seatNo", "side", "amount")
				.containsExactly(org.assertj.core.groups.Tuple.tuple(1, "HIGH", 95L),
						org.assertj.core.groups.Tuple.tuple(2, "LOW", 95L));
		assertThat(player(settled, 2).declaration()).isEqualTo(Declaration.LOW);
		assertThat(balance(host)).isEqualTo(9_995);
		assertThat(balance(guest)).isEqualTo(9_995);
		assertThat(count("SELECT count(*) FROM hilo_pot_winners WHERE round_id = ?", settled.roundId())).isEqualTo(2);
		assertThat(count("SELECT fee FROM hilo_pots WHERE round_id = ?", settled.roundId())).isEqualTo(10);
	}

	@Test
	void leavingDuringDeclareDeclaresHighRightAway() {
		// 2026-11-11 점검 ㉑: 예전에는 선언 단계에 나가면 다른 사람이 선언하거나 시간이 끝날 때까지 모두 기다렸다.
		long host = newUser();
		long guest = newUser();
		long roomId = toDeclare(host, guest);
		declare(guest, roomId, Declaration.LOW);
		hilo.leave(host, roomId, new RoomRequest(UUID.randomUUID()));
		HandView settled = hilo.room(guest, roomId).hand();
		assertThat(settled.phase()).isEqualTo(HiLoRound.Phase.SETTLED);
		assertThat(player(settled, 1).declaration()).isEqualTo(Declaration.HIGH);
	}

	@Test
	void declareRulesAndTimeoutCountsAsHigh() throws Exception {
		long host = newUser();
		long guest = newUser();
		long roomId = toDeclare(host, guest);
		long roundId = hilo.room(host, roomId).hand().roundId();

		assertCode(() -> declare(guest, roomId, Declaration.SWING), null);
		assertCode(() -> declare(guest, roomId, Declaration.HIGH), "ALREADY_DECLARED");
		// 시간이 지나면 고르지 않은 방장은 하이로 본다. 스윙한 손님은 하이를 못 이겨 아무것도 받지 못한다.
		jdbc.sql("UPDATE hilo_rounds SET deadline_at = now() - interval '1 second' WHERE round_id = ?").param(roundId).update();
		hilo.timeoutRound(roundId);
		// 방장이 조회하면 돌아온 것으로 보므로 손님 화면으로 확인한다.
		RoomView seen = hilo.room(guest, roomId);
		HandView settled = seen.hand();
		assertThat(settled.phase()).isEqualTo(HiLoRound.Phase.SETTLED);
		assertThat(player(settled, 1).declaration()).isEqualTo(Declaration.HIGH);
		assertThat(balance(host)).isEqualTo(9_900 + 190);
		assertThat(seat(seen, 1).away()).isTrue();

		mvc.perform(get("/api/hilo/rooms/" + roomId).header(DevHeaderAuthenticationFilter.HEADER, guest))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.hand.pots[0].shares[0].side").value("ALL"))
				.andExpect(jsonPath("$.hand.deck").doesNotExist());
		mvc.perform(post("/api/hilo/rounds/" + roundId + "/declare").contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"declaration\":\"HIGH\"}"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void noLowHandCannotDeclareLowAndFoldWinNeedsNoDeclaration() {
		long host = newUser();
		long guest = newUser();
		// 방장 2C 2D 2H 2S 5C 6C 7C(숫자 4가지뿐이라 로우 없음).
		long roomId = toDeclare(host, guest, "2C 3C 2D 3D 2H 3H 4C 4D 2S 4S 5C 5D 6C 6D 7C 8D");
		assertCode(() -> declare(host, roomId, Declaration.LOW), "NO_LOW_HAND");

		long other = newUser();
		long another = newUser();
		long second = create(other);
		join(another, second);
		decks.next.add(cards(HiLoRulesTest.DECK));
		hilo.start(other, second, new RoomRequest(UUID.randomUUID()));
		chooseBoth(other, another, second);
		HandView hand = hilo.room(other, second).hand();
		long actor = hand.actorSeatNo() == 1 ? other : another;
		HandView settled = act(actor, second, SevenPokerAction.DIE).hand();
		assertThat(settled.phase()).isEqualTo(HiLoRound.Phase.SETTLED);
		assertThat(settled.showdown()).isFalse();
	}

	@Test
	void seatedPlayersCannotSitAtAnotherPokerTable() {
		long host = newUser();
		create(host);
		assertCode(() -> holdem.createRoom(host, new HoldemService.CreateRoomRequest(UUID.randomUUID(), "홀덤")),
				"ALREADY_SEATED");
		assertCode(() -> hilo.createRoom(host, new CreateRoomRequest(UUID.randomUUID(), "또")), "ALREADY_SEATED");
	}

	// --- 도우미 ---

	private long toDeclare(long host, long guest) {
		return toDeclare(host, guest, HiLoRulesTest.DECK);
	}

	/** 방을 열고 초이스(4번째 버리고 3번째 공개) 뒤 끝까지 체크해 선언 단계로 간다. */
	private long toDeclare(long host, long guest, String deck) {
		long roomId = create(host);
		join(guest, roomId);
		decks.next.add(cards(deck));
		hilo.start(host, roomId, new RoomRequest(UUID.randomUUID()));
		chooseBoth(host, guest, roomId);
		RoomView view = hilo.room(host, roomId);
		while (view.hand().phase() == HiLoRound.Phase.BETTING) {
			view = act(view.hand().actorSeatNo() == 1 ? host : guest, roomId, SevenPokerAction.CHECK);
		}
		return roomId;
	}

	private void chooseBoth(long host, long guest, long roomId) {
		long roundId = hilo.room(host, roomId).hand().roundId();
		hilo.choose(host, roundId, new ChoiceRequest(UUID.randomUUID(), 3, 2));
		hilo.choose(guest, roundId, new ChoiceRequest(UUID.randomUUID(), 3, 2));
	}

	private RoomView act(long userId, long roomId, SevenPokerAction action) {
		HandView hand = hilo.room(userId, roomId).hand();
		return hilo.act(userId, hand.roundId(), new ActionRequest(UUID.randomUUID(), action, hand.version()));
	}

	private RoomView declare(long userId, long roomId, Declaration declaration) {
		HandView hand = hilo.room(userId, roomId).hand();
		return hilo.declare(userId, hand.roundId(), new DeclareRequest(UUID.randomUUID(), declaration));
	}

	@Test
	void roomIdleWithoutAnyHandIsClosedAndFreesEveryone() {
		long host = newUser();
		long guest = newUser();
		long roomId = create(host);
		join(guest, roomId);
		hilo.closeIdleRoom(roomId);
		assertThat(hilo.rooms(host).myRoomId()).isEqualTo(roomId);

		jdbc.sql("UPDATE hilo_rooms SET last_activity_at = now() - make_interval(mins => :m) WHERE session_id = :id")
				.param("m", com.voicedeal.sevenpoker.SevenPokerRules.IDLE_ROOM_MINUTES + 1).param("id", roomId).update();
		hilo.closeIdleRoom(roomId);
		assertThat(hilo.rooms(host).myRoomId()).isNull();
		assertThat(hilo.rooms(guest).myRoomId()).isNull();
	}

	private long newUser() {
		return users.create("하이로우").userId();
	}

	private long create(long host) {
		return hilo.createRoom(host, new CreateRoomRequest(UUID.randomUUID(), "초보방")).roomId();
	}

	private RoomView join(long userId, long roomId) {
		return hilo.join(userId, roomId, new RoomRequest(UUID.randomUUID()));
	}

	private static PlayerView player(HandView hand, int seatNo) {
		return hand.players().stream().filter(p -> p.seatNo() == seatNo).findFirst().orElseThrow();
	}

	private static HiLoService.SeatView seat(RoomView room, int seatNo) {
		return room.seats().stream().filter(s -> s.seatNo() == seatNo).findFirst().orElseThrow();
	}

	/** code가 null이면 예외 없이 끝나야 한다. */
	private static void assertCode(Runnable action, String code) {
		if (code == null) {
			action.run();
			return;
		}
		assertThatThrownBy(action::run)
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(code));
	}

	private long balance(long userId) {
		return jdbc.sql("SELECT chip_balance FROM users WHERE id = ?").param(userId).query(Long.class).single();
	}

	private long count(String sql, long id) {
		return jdbc.sql(sql).param(id).query(Long.class).single();
	}
}
