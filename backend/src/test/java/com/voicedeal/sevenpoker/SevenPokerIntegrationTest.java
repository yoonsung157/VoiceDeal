package com.voicedeal.sevenpoker;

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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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

import com.voicedeal.blackjack.BlackjackService;
import com.voicedeal.card.Card;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.sevenpoker.SevenPokerService.ActionRequest;
import com.voicedeal.sevenpoker.SevenPokerService.ChoiceRequest;
import com.voicedeal.sevenpoker.SevenPokerService.CreateRoomRequest;
import com.voicedeal.sevenpoker.SevenPokerService.HandView;
import com.voicedeal.sevenpoker.SevenPokerService.PlayerView;
import com.voicedeal.sevenpoker.SevenPokerService.RoomRequest;
import com.voicedeal.sevenpoker.SevenPokerService.RoomView;
import com.voicedeal.user.UserService;

/**
 * 세븐 포커 방·판 API와 칩 거래를 실제 PostgreSQL(voicedeal_test의 임시 스키마)에서 검증한다.
 * 서버 시간 처리는 끄고, 마감 시각을 지난 것으로 바꾼 뒤 서비스를 직접 부른다.
 * 기본 카드는 방장(1번 좌석) [2c 3c 4c Kd], 2번 좌석 [5h 6h 7h As]을 받아 둘 다 첫 장을 버리고 마지막 장을 공개한다.
 * 4구는 방장 9d·2번 8s라 2번(A)이 먼저 행동하고, 끝까지 가면 방장의 9 원페어가 2번의 8 원페어를 이긴다.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class SevenPokerIntegrationTest {

	private static final String SCHEMA = "vd_7p_" + UUID.randomUUID().toString().replace("-", "");
	private static final String BASIC = "2c 5h 3c 6h 4c 7h Kd As 9d 8s 9h 8d 2d 3d Qc Js";

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		String url = System.getenv("TEST_DB_URL");
		registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
		registry.add("spring.datasource.username", () -> System.getenv("TEST_DB_USER"));
		registry.add("spring.datasource.password", () -> System.getenv("TEST_DB_PASSWORD"));
		registry.add("spring.flyway.schemas", () -> SCHEMA);
		registry.add("spring.datasource.hikari.maximum-pool-size", () -> "10");
		registry.add("voicedeal.seven-poker.scheduler", () -> "false");
	}

	@AfterAll
	static void dropSchema() throws SQLException {
		try (Connection admin = DriverManager.getConnection(System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USER"),
				System.getenv("TEST_DB_PASSWORD")); Statement statement = admin.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		}
	}

	/** 다음 판의 앞쪽 카드 순서. 뒤에는 앞쪽에 없는 카드를 실제 셔플 순서로 붙인다. */
	static class ScriptedDecks extends SevenPokerDeckFactory {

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
	SevenPokerService poker;

	@Autowired
	SevenPokerRepository repository;

	@Autowired
	BlackjackService blackjack;

	@Autowired
	ScriptedDecks decks;

	@BeforeEach
	void clearScript() {
		decks.next.clear();
	}

	// --- 방 ---

	@Test
	void createJoinAndStartTakesAnteFromEveryone() {
		long host = newUser();
		long guest = newUser();
		long roomId = create(host);
		join(guest, roomId);
		decks.next.add(Cards.list(BASIC));

		RoomView started = poker.start(host, roomId, new RoomRequest(UUID.randomUUID()));

		HandView hand = started.hand();
		assertThat(hand.phase()).isEqualTo(SevenPokerRound.Phase.CHOICE);
		assertThat(hand.roundNo()).isEqualTo(1);
		assertThat(hand.pot()).isEqualTo(200);
		assertThat(hand.deadlineAt()).isNotNull();
		assertThat(balance(host)).isEqualTo(9_900);
		assertThat(balance(guest)).isEqualTo(9_900);
		assertThat(transactionRows(host)).containsExactly("POT_DEBIT:-100:9900");
		assertThat(betRows(guest)).containsExactly("SEVEN_POKER:100:ACCEPTED");

		// 각자 자기 숨은 카드만 본다
		RoomView seenByGuest = poker.room(guest, roomId);
		assertThat(player(seenByGuest.hand(), 2).downCards()).isEqualTo(Cards.list("5h 6h 7h As"));
		assertThat(player(seenByGuest.hand(), 1).downCards()).isEmpty();
		assertThat(player(seenByGuest.hand(), 1).downCount()).isEqualTo(4);
		assertThat(seenByGuest.mySeatNo()).isEqualTo(2);
	}

	@Test
	void roomRulesRejectWrongSeatsAndStarts() {
		long host = newUser();
		long roomId = create(host);
		assertCode(() -> poker.start(host, roomId, new RoomRequest(UUID.randomUUID())), "NOT_ENOUGH_PLAYERS");
		assertCode(() -> create(host), "ALREADY_SEATED");

		long poor = newUser();
		setBalance(poor, 999);
		assertCode(() -> join(poor, roomId), "INSUFFICIENT_BALANCE");

		long second = newUser();
		join(second, roomId);
		assertCode(() -> poker.start(second, roomId, new RoomRequest(UUID.randomUUID())), "NOT_HOST");
		join(newUser(), roomId);
		join(newUser(), roomId);
		assertCode(() -> join(newUser(), roomId), "ROOM_FULL");
		assertThat(poker.rooms(host).myRoomId()).isEqualTo(roomId);
	}

	@Test
	void roomIdleWithoutAnyHandIsClosedAndFreesEveryone() {
		// 첫 판을 시작하지 않은 채 버려진 방(친구 초대 방 포함)은 30분 뒤 닫혀, 앉은 사람이 다른 게임을 할 수 있게 된다.
		long host = newUser();
		long guest = newUser();
		long roomId = create(host);
		join(guest, roomId);
		poker.closeIdleRoom(roomId);
		assertThat(poker.rooms(host).myRoomId()).isEqualTo(roomId);

		ageRoom(roomId, SevenPokerRules.IDLE_ROOM_MINUTES + 1);
		assertThat(repository.idleRooms(SevenPokerRules.IDLE_ROOM_MINUTES)).contains(roomId);
		poker.closeIdleRoom(roomId);

		assertThat(poker.rooms(host).myRoomId()).isNull();
		assertThat(poker.rooms(guest).myRoomId()).isNull();
		assertCode(() -> poker.room(host, roomId), "ROOM_NOT_FOUND");
		assertThat(balance(host)).isEqualTo(10_000);
		blackjack.start(host, new BlackjackService.StartRequest(UUID.randomUUID(), 100L, 0));
	}

	@Test
	void openingTheRoomOrAHandInProgressKeepsTheRoom() {
		long host = newUser();
		long guest = newUser();
		long waiting = create(host);
		ageRoom(waiting, SevenPokerRules.IDLE_ROOM_MINUTES + 1);
		poker.room(host, waiting);
		poker.closeIdleRoom(waiting);
		assertThat(poker.rooms(host).myRoomId()).isEqualTo(waiting);
		poker.leave(host, waiting, new RoomRequest(UUID.randomUUID()));

		long playing = startedRoom(host, guest);
		ageRoom(playing, SevenPokerRules.IDLE_ROOM_MINUTES + 1);
		assertThat(repository.idleRooms(SevenPokerRules.IDLE_ROOM_MINUTES)).doesNotContain(playing);
		poker.closeIdleRoom(playing);
		assertThat(poker.room(guest, playing).hand()).isNotNull();
	}

	@Test
	void seatedPlayerCannotStartOtherGames() {
		long host = newUser();
		create(host);
		assertCode(() -> blackjack.start(host, new BlackjackService.StartRequest(UUID.randomUUID(), 100L, 0)),
				"SEATED_IN_SEVEN_POKER");
	}

	// --- 판 진행과 정산 ---

	@Test
	void checkedDownHandPaysWinnerMinusFiveStepFeeAndKeepsChipTotal() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		long roundId = chooseBoth(host, guest, roomId);

		act(guest, roomId, SevenPokerAction.BBING);
		act(host, roomId, SevenPokerAction.CALL);
		RoomView view = playOut(roomId, host, guest, SevenPokerAction.CHECK);

		HandView hand = view.hand();
		assertThat(hand.phase()).isEqualTo(SevenPokerRound.Phase.SETTLED);
		assertThat(hand.showdown()).isTrue();
		assertThat(hand.pots()).containsExactly(new SevenPokerService.PotView(400, 20, 1));
		assertThat(balance(host)).isEqualTo(10_180);
		assertThat(balance(guest)).isEqualTo(9_800);
		assertThat(balance(host) + balance(guest) + fees(roundId)).isEqualTo(20_000);
		assertThat(transactionRows(host)).containsExactly("POT_DEBIT:-100:9900", "POT_DEBIT:-100:9800",
				"SETTLEMENT:380:10180");
		assertThat(betRows(host)).containsExactly("SEVEN_POKER:200:SETTLED:WIN:380");
		assertThat(betRows(guest)).containsExactly("SEVEN_POKER:200:SETTLED:LOSE:0");
		// 끝까지 간 판은 남은 사람의 숨은 카드가 모두에게 보인다
		assertThat(player(poker.room(guest, roomId).hand(), 1).downCards()).isEqualTo(Cards.list("3c 4c Qc"));
		assertThat(player(hand, 1).handName()).isEqualTo("원페어");
		assertThat(view.nextHandAt()).isNotNull();
		assertThat(count("SELECT count(*) FROM seven_poker_rounds WHERE deadline_at IS NULL AND round_id = ?", roundId))
				.isOne();
	}

	@Test
	void everyoneElseDyingReturnsUncalledBetAndPaysPotMinusFee() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		chooseBoth(host, guest, roomId);

		act(guest, roomId, SevenPokerAction.BBING);
		RoomView view = act(host, roomId, SevenPokerAction.DIE);

		assertThat(view.hand().showdown()).isFalse();
		assertThat(balance(guest)).isEqualTo(10_090);
		assertThat(balance(host)).isEqualTo(9_900);
		assertThat(transactionRows(guest)).containsExactly("POT_DEBIT:-100:9900", "POT_DEBIT:-100:9800",
				"POT_RETURN:100:9900", "SETTLEMENT:190:10090");
		// 다이로 끝난 판의 숨은 카드는 보이지 않는다
		assertThat(player(poker.room(host, roomId).hand(), 2).downCards()).isEmpty();
	}

	/** 쓰기 응답은 DB를 다시 읽지 않고 손에 있는 판으로 만들지만, 다시 조회한 것과 같아야 한다(백엔드 점검 2-2). */
	@Test
	void writeResponsesMatchAFreshRead() {
		long host = newUser();
		long guest = newUser();
		long roomId = create(host);
		join(guest, roomId);
		decks.next.add(Cards.list(BASIC));
		RoomView started = poker.start(host, roomId, new RoomRequest(UUID.randomUUID()));
		assertSameAsFreshRead(started, host, roomId);
		long roundId = started.hand().roundId();

		assertSameAsFreshRead(poker.choose(host, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 3)), host, roomId);
		assertSameAsFreshRead(poker.choose(guest, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 3)), guest, roomId);
		assertSameAsFreshRead(act(guest, roomId, SevenPokerAction.BBING), guest, roomId);
		RoomView settled = act(host, roomId, SevenPokerAction.DIE);
		assertThat(settled.hand().phase()).isEqualTo(SevenPokerRound.Phase.SETTLED);
		assertThat(settled.hand().deadlineAt()).isNull();
		assertSameAsFreshRead(settled, host, roomId);
	}

	private void assertSameAsFreshRead(RoomView response, long userId, long roomId) {
		RoomView fresh = poker.room(userId, roomId);
		assertThat(response.hand()).isEqualTo(fresh.hand());
		assertThat(response.seats()).isEqualTo(fresh.seats());
		assertThat(response.hostUserId()).isEqualTo(fresh.hostUserId());
		assertThat(response.nextHandAt()).isEqualTo(fresh.nextHandAt());
		assertThat(response.balance()).isEqualTo(fresh.balance());
	}

	@Test
	void sameRequestReplaysAndStaleOrWrongTurnIsRejected() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		long roundId = chooseBoth(host, guest, roomId);
		long version = poker.room(guest, roomId).hand().version();

		ActionRequest bbing = new ActionRequest(UUID.randomUUID(), SevenPokerAction.BBING, version);
		RoomView first = poker.act(guest, roundId, bbing);
		RoomView again = poker.act(guest, roundId, bbing);
		assertThat(again).isEqualTo(first);
		assertThat(balance(guest)).isEqualTo(9_800);
		assertCode(() -> poker.act(guest, roundId,
				new ActionRequest(bbing.requestId(), SevenPokerAction.HALF, version)), "REQUEST_CONFLICT");

		assertCode(() -> poker.act(host, roundId, new ActionRequest(UUID.randomUUID(), SevenPokerAction.CALL, version)),
				"STALE_STATE");
		long now = first.hand().version();
		assertCode(() -> poker.act(guest, roundId, new ActionRequest(UUID.randomUUID(), SevenPokerAction.CALL, now)),
				"ACTION_NOT_ALLOWED");
		assertCode(() -> poker.choose(host, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 1)), "CHOICE_CLOSED");
		assertCode(() -> poker.act(newUser(), roundId, new ActionRequest(UUID.randomUUID(), SevenPokerAction.CALL, now)),
				"NOT_IN_HAND");
	}

	@Test
	void simultaneousChoicesAreBothApplied() throws Exception {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		long roundId = poker.room(host, roomId).hand().roundId();

		List<Object> results = runConcurrently(List.of(
				() -> poker.choose(host, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 3)),
				() -> poker.choose(guest, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 3))));

		assertThat(results).allMatch(RoomView.class::isInstance);
		HandView hand = poker.room(host, roomId).hand();
		assertThat(hand.phase()).isEqualTo(SevenPokerRound.Phase.BETTING);
		assertThat(hand.actorSeatNo()).isEqualTo(2);
		assertThat(player(hand, 1).upCards()).isEqualTo(Cards.list("Kd 9d"));
	}

	// --- 시간 초과·나가기 ---

	@Test
	void timedOutPlayerIsMarkedAwayAndRemovedBeforeNextHand() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		long roundId = poker.room(host, roomId).hand().roundId();
		poker.choose(guest, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 3));

		// 아직 마감 전이면 아무것도 하지 않는다
		poker.timeoutRound(roundId);
		assertThat(poker.room(guest, roomId).hand().phase()).isEqualTo(SevenPokerRound.Phase.CHOICE);

		expire(roundId);
		poker.timeoutRound(roundId);
		HandView hand = poker.room(guest, roomId).hand();
		assertThat(hand.phase()).isEqualTo(SevenPokerRound.Phase.BETTING);
		// 방장은 자동으로 가장 낮은 2c를 버리고 3c를 공개했다
		assertThat(player(hand, 1).upCards()).isEqualTo(Cards.list("3c 9d"));

		// 방장 차례는 시간 초과(체크 또는 다이), 2번은 체크
		while (hand.phase() == SevenPokerRound.Phase.BETTING) {
			if (hand.actorSeatNo() == 1) {
				expire(roundId);
				poker.timeoutRound(roundId);
			}
			else {
				act(guest, roomId, SevenPokerAction.CHECK);
			}
			hand = poker.room(guest, roomId).hand();
		}
		assertThat(seat(poker.room(guest, roomId), 1).away()).isTrue();

		dueNextHand(roomId);
		poker.startDueHand(roomId);
		RoomView after = poker.room(guest, roomId);
		assertThat(after.seats()).extracting(SevenPokerService.SeatView::userId).containsExactly(guest);
		assertThat(after.hostUserId()).isEqualTo(guest);
		assertThat(after.hand().roundNo()).isEqualTo(1);
		assertThat(after.nextHandAt()).isNull();

		// 혼자 기다리던 방에 누가 앉으면 다음 판을 예약한다
		RoomView joined = join(newUser(), roomId);
		assertThat(joined.nextHandAt()).isNotNull();
	}

	@Test
	void awayPlayerWhoComesBackKeepsSeat() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		long roundId = chooseBoth(host, guest, roomId);
		// 2번이 두 번 시간 초과(체크, 다이)해 판이 끝난다
		expire(roundId);
		poker.timeoutRound(roundId);
		act(host, roomId, SevenPokerAction.BBING);
		expire(roundId);
		poker.timeoutRound(roundId);
		RoomView settled = poker.room(host, roomId);
		assertThat(settled.hand().phase()).isEqualTo(SevenPokerRound.Phase.SETTLED);
		assertThat(seat(settled, 2).away()).isTrue();

		assertThat(seat(poker.room(guest, roomId), 2).away()).isFalse();
		decks.next.add(Cards.list(BASIC));
		dueNextHand(roomId);
		poker.startDueHand(roomId);
		assertThat(poker.room(host, roomId).hand().roundNo()).isEqualTo(2);
	}

	@Test
	void leavingOnOwnTurnDiesAndFreesSeatAfterHand() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		chooseBoth(host, guest, roomId);

		RoomView view = poker.leave(guest, roomId, new RoomRequest(UUID.randomUUID()));

		assertThat(view.hand().phase()).isEqualTo(SevenPokerRound.Phase.SETTLED);
		assertThat(player(view.hand(), 2).folded()).isTrue();
		assertThat(view.mySeatNo()).isNull();
		assertThat(balance(host)).isEqualTo(10_090);
		assertThat(view.nextHandAt()).isNull();
		assertThat(poker.rooms(guest).myRoomId()).isNull();
		// 판이 끝났으니 다른 게임을 할 수 있다
		blackjack.start(guest, new BlackjackService.StartRequest(UUID.randomUUID(), 100L, 0));
	}

	@Test
	void leavingBeforeOwnTurnWaitsForTurnThenDies() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		chooseBoth(host, guest, roomId);

		RoomView view = poker.leave(host, roomId, new RoomRequest(UUID.randomUUID()));
		assertThat(view.hand().phase()).isEqualTo(SevenPokerRound.Phase.BETTING);
		assertThat(seat(view, 1).leaving()).isTrue();

		RoomView settled = act(guest, roomId, SevenPokerAction.BBING);
		assertThat(settled.hand().phase()).isEqualTo(SevenPokerRound.Phase.SETTLED);
		assertThat(settled.seats()).extracting(SevenPokerService.SeatView::userId).containsExactly(guest);
		assertThat(settled.hostUserId()).isEqualTo(guest);
	}

	@Test
	void foldedPlayerWhoLeavesKeepsSeatUntilHandSettles() {
		long host = newUser();
		long second = newUser();
		long third = newUser();
		long roomId = create(host);
		join(second, roomId);
		join(third, roomId);
		poker.start(host, roomId, new RoomRequest(UUID.randomUUID()));
		long roundId = poker.room(host, roomId).hand().roundId();
		for (long user : List.of(host, second, third)) {
			poker.choose(user, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 3));
		}

		// 처음 차례인 사람이 다이하고 나가기를 눌러도, 판이 끝날 때까지는 자리에 남아 다른 게임을 시작할 수 없다.
		long folder = userAt(poker.room(host, roomId), poker.room(host, roomId).hand().actorSeatNo());
		act(folder, roomId, SevenPokerAction.DIE);
		RoomView left = poker.leave(folder, roomId, new RoomRequest(UUID.randomUUID()));
		assertThat(left.mySeatNo()).isNotNull();
		assertThat(left.seats()).filteredOn(seat -> seat.userId() == folder).singleElement()
				.extracting(SevenPokerService.SeatView::leaving).isEqualTo(true);
		assertCode(() -> blackjack.start(folder, new BlackjackService.StartRequest(UUID.randomUUID(), 100L, 0)),
				"SEATED_IN_SEVEN_POKER");

		// 남은 두 사람이 끝까지 치면 판이 정산되고 다이한 사람은 그때 일어난다.
		RoomView view = poker.room(host, roomId);
		while (view.hand().phase() == SevenPokerRound.Phase.BETTING) {
			long actor = userAt(view, view.hand().actorSeatNo());
			view = actAny(actor, roomId, SevenPokerAction.CHECK, SevenPokerAction.CALL, SevenPokerAction.BBING);
		}
		assertThat(view.hand().phase()).isEqualTo(SevenPokerRound.Phase.SETTLED);
		assertThat(view.seats()).extracting(SevenPokerService.SeatView::userId).doesNotContain(folder);
		assertThat(balance(host) + balance(second) + balance(third) + fees(roundId)).isEqualTo(30_000);
		blackjack.start(folder, new BlackjackService.StartRequest(UUID.randomUUID(), 100L, 0));
	}

	@Test
	void playerBelowAnteStandsUpBeforeNextHandAndLastLeaverClosesRoom() {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);
		chooseBoth(host, guest, roomId);
		act(guest, roomId, SevenPokerAction.BBING);
		act(host, roomId, SevenPokerAction.DIE);
		setBalance(host, 50);

		dueNextHand(roomId);
		poker.startDueHand(roomId);
		assertThat(poker.room(guest, roomId).seats()).extracting(SevenPokerService.SeatView::userId)
				.containsExactly(guest);

		poker.leave(guest, roomId, new RoomRequest(UUID.randomUUID()));
		assertThat(poker.rooms(guest).rooms()).noneMatch(room -> room.id() == roomId);
		assertCode(() -> poker.room(guest, roomId), "ROOM_NOT_FOUND");
	}

	@Test
	void httpHidesOtherPlayersCards() throws Exception {
		long host = newUser();
		long guest = newUser();
		long roomId = startedRoom(host, guest);

		mvc.perform(get("/api/seven-poker/rooms/" + roomId).header(DevHeaderAuthenticationFilter.HEADER, guest))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.hand.players[0].downCards").isEmpty())
				.andExpect(jsonPath("$.hand.players[1].downCards.length()").value(4))
				.andExpect(jsonPath("$.hand.deck").doesNotExist());
		mvc.perform(post("/api/seven-poker/rooms").header(DevHeaderAuthenticationFilter.HEADER, newUser())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"name\":\" \"}"))
				.andExpect(status().isBadRequest());
		mvc.perform(post("/api/seven-poker/rounds/" + poker.room(host, roomId).hand().roundId() + "/choice")
				.header(DevHeaderAuthenticationFilter.HEADER, host)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"discard\":1,\"open\":1}"))
				.andExpect(status().isBadRequest());
	}

	// --- 도우미 ---

	private long newUser() {
		return users.create("포커").userId();
	}

	/** 방의 마지막 활동 시각을 minutes분 전으로 돌린다. */
	private void ageRoom(long roomId, int minutes) {
		jdbc.sql("UPDATE seven_poker_rooms SET last_activity_at = now() - make_interval(mins => :m) WHERE session_id = :id")
				.param("m", minutes).param("id", roomId).update();
	}

	private long create(long host) {
		return poker.createRoom(host, new CreateRoomRequest(UUID.randomUUID(), "초보방")).roomId();
	}

	private RoomView join(long userId, long roomId) {
		return poker.join(userId, roomId, new RoomRequest(UUID.randomUUID()));
	}

	/** 방장·손님이 앉고 기본 카드로 첫 판을 시작한다. */
	private long startedRoom(long host, long guest) {
		long roomId = create(host);
		join(guest, roomId);
		decks.next.add(Cards.list(BASIC));
		poker.start(host, roomId, new RoomRequest(UUID.randomUUID()));
		return roomId;
	}

	private long chooseBoth(long host, long guest, long roomId) {
		long roundId = poker.room(host, roomId).hand().roundId();
		poker.choose(host, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 3));
		poker.choose(guest, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 3));
		return roundId;
	}

	private RoomView act(long userId, long roomId, SevenPokerAction action) {
		HandView hand = poker.room(userId, roomId).hand();
		return poker.act(userId, hand.roundId(), new ActionRequest(UUID.randomUUID(), action, hand.version()));
	}

	/** 판이 끝날 때까지 차례가 된 사람이 같은 행동을 한다. */
	private RoomView playOut(long roomId, long host, long guest, SevenPokerAction action) {
		RoomView view = poker.room(host, roomId);
		while (view.hand().phase() == SevenPokerRound.Phase.BETTING) {
			view = act(view.hand().actorSeatNo() == 1 ? host : guest, roomId, action);
		}
		return view;
	}

	private static long userAt(RoomView room, int seatNo) {
		return seat(room, seatNo).userId();
	}

	/** 차례인 사람이 앞에서부터 할 수 있는 첫 행동을 한다. */
	private RoomView actAny(long userId, long roomId, SevenPokerAction... actions) {
		for (SevenPokerAction action : actions) {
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

	private static SevenPokerService.SeatView seat(RoomView room, int seatNo) {
		return room.seats().stream().filter(s -> s.seatNo() == seatNo).findFirst().orElseThrow();
	}

	private void expire(long roundId) {
		jdbc.sql("UPDATE seven_poker_rounds SET deadline_at = now() - interval '1 second' WHERE round_id = ?")
				.param(roundId).update();
	}

	private void dueNextHand(long roomId) {
		jdbc.sql("UPDATE seven_poker_rooms SET next_hand_at = now() - interval '1 second' WHERE session_id = ?")
				.param(roomId).update();
	}

	private long fees(long roundId) {
		return count("SELECT COALESCE(sum(fee), 0) FROM seven_poker_pots WHERE round_id = ?", roundId);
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

	private static List<Object> runConcurrently(List<java.util.concurrent.Callable<Object>> tasks) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
		CountDownLatch ready = new CountDownLatch(tasks.size());
		CountDownLatch go = new CountDownLatch(1);
		try {
			List<Future<Object>> futures = new ArrayList<>();
			for (var task : tasks) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					go.await();
					try {
						return task.call();
					} catch (ApiException e) {
						return e;
					}
				}));
			}
			ready.await();
			go.countDown();
			List<Object> results = new ArrayList<>();
			for (Future<Object> future : futures) {
				results.add(future.get());
			}
			return results;
		} finally {
			pool.shutdownNow();
		}
	}
}
