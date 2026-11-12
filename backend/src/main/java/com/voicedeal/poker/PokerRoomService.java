package com.voicedeal.poker;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.card.Card;
import com.voicedeal.card.CardStack;
import com.voicedeal.chip.ChipService;
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.poker.PokerTableRepository.Room;
import com.voicedeal.poker.PokerTableRepository.SeatRow;
import com.voicedeal.sevenpoker.SevenPokerNotifier;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectMapper;

/**
 * 세 포커 게임(세븐 포커·홀덤·하이로우)이 같이 쓰는 방과 판 처리(백엔드 점검 3-2·3-3): 방 만들기·들어가기·나가기·시작,
 * 잠금, 판 열기(앤티·블라인드), 시간 초과, 판 뒤 처리(나가기 예약자 다이), 정산 기록, 좌석 비우기, 빈 방 정리, 화면 정보.
 * 게임마다 다른 것(엔진 다루기, 화면의 판 정보, 팟 기록, 규칙 묶음)만 하위 클래스가 정한다.
 * <p>
 * 칩은 잔액에서 바로 쓰고(앤티·블라인드·베팅마다 POT_DEBIT), 정산 때 받지 않은 베팅(POT_RETURN)과 팟(SETTLEMENT)을 넣는다.
 * 잠금 순서는 방 → 판 → 관련 사용자(id 순)다. 한 행동의 정산이 여러 사람 잔액을 바꾸므로 다른 게임과 달리 방을 먼저 잠근다.
 * 같은 방의 모든 쓰기는 방 잠금으로 직렬화되고, 한 사용자는 포커 방 하나에만 앉을 수 있다.
 * 앤티·정산처럼 사람이 보낸 요청이 아닌 칩 이동은 사용자마다 서버가 요청 기록을 만들어 거래를 그 사용자의 요청에 연결한다.
 * 알림은 세 게임이 세븐 포커 WebSocket을 함께 쓴다(방 번호는 게임과 상관없이 겹치지 않음).
 *
 * @param <R> 판 엔진
 * @param <S> 판 엔진의 저장 상태
 * @param <V> 방 화면 응답
 */
public abstract class PokerRoomService<R extends PokerRound, S, V> {

	public record CreateRoomRequest(UUID requestId, String name) {
	}

	/** 들어가기·나가기·첫 판 시작. */
	public record RoomRequest(UUID requestId) {
	}

	/** myRoomId는 지금 앉아 있는 방(없으면 null). */
	public record RoomList(Long myRoomId, List<PokerTableRepository.RoomSummary> rooms) {
	}

	/** avatar는 그 회원이 착용한 상점 캐릭터 ID(같은 테이블 모두에게 보임). */
	public record SeatView(int seatNo, long userId, String nickname, boolean host, boolean away, boolean leaving, String avatar, String nameFrame, String nameColor) {
	}

	/** 엔진 좌석 번호 순서의 판 참여자. */
	public record Player(long sessionPlayerId, long userId, int seatNo) {
	}

	/** {prefix}_rounds.state에 저장하는 서버 전용 상태. timedOut은 이 판에서 시간 초과된 엔진 좌석이다. */
	public record Stored<S>(S round, List<Card> deck, List<Player> players, Set<Integer> timedOut) {
	}

	/**
	 * 게임마다 다른 이름과 규칙 값. type은 게임 종류이자 요청 기록 이름 앞부분(SEVEN_POKER_CREATE 등), name은 오류 문구의 게임 이름,
	 * dealAction은 판을 열 때 내는 칩의 요청 이름(앤티·블라인드), firstSeconds는 판을 연 뒤 첫 마감(초이스·첫 베팅)이다.
	 */
	public record Game(String type, String name, int minSeats, int maxSeats, long minBuyIn,
			String insufficientBalanceMessage, int nextHandSeconds, int betSeconds, int firstSeconds,
			int idleRoomMinutes, String dealAction) {

		String action(String suffix) {
			return type + "_" + suffix;
		}
	}

	/**
	 * 한 요청 안에서 다루는 판. row(상태·버전)와 deadline은 이 요청에서 저장한 대로 따라가므로, 응답을 만들 때 DB에서 다시 읽지 않는다.
	 */
	protected static final class Hand<R> {
		public GameSessionRepository.Round row;
		public Instant deadline;
		public final List<Player> players;
		public final R round;
		public final CardStack deck;
		public final Set<Integer> timedOut;

		Hand(GameSessionRepository.Round row, List<Player> players, R round, List<Card> deck, Set<Integer> timedOut,
				Instant deadline) {
			this.row = row;
			this.deadline = deadline;
			this.players = players;
			this.round = round;
			this.deck = new CardStack(deck);
			this.timedOut = new TreeSet<>(timedOut);
		}

		/** game_rounds의 버전을 하나 올린 것(bumpVersion·settleRound)을 따라간다. */
		void bumped(String status) {
			row = new GameSessionRepository.Round(row.id(), row.sessionId(), row.roundNo(), status, row.version() + 1);
		}

		public int seatOf(long userId) {
			for (int i = 0; i < players.size(); i++) {
				if (players.get(i).userId() == userId) {
					return i;
				}
			}
			return -1;
		}
	}

	protected final UserRepository users;
	protected final IdempotentRequests requests;
	protected final GameSessionRepository sessions;
	protected final PokerTableRepository poker;
	protected final ChipTransactionRepository transactions;
	protected final ObjectMapper mapper;
	protected final SevenPokerNotifier notifier;
	protected final Game game;
	private final Class<V> viewType;
	private final JavaType storedType;

	protected PokerRoomService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			PokerTableRepository poker, ChipTransactionRepository transactions, ObjectMapper mapper,
			SevenPokerNotifier notifier, Game game, Class<V> viewType, Class<S> stateType) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.poker = poker;
		this.transactions = transactions;
		this.mapper = mapper;
		this.notifier = notifier;
		this.game = game;
		this.viewType = viewType;
		this.storedType = mapper.getTypeFactory().constructParametricType(Stored.class, stateType);
	}

	// --- 게임마다 다른 것 ---

	protected abstract R restore(S state);

	protected abstract S state(R round);

	protected abstract List<Card> newDeck();

	/** 판을 연다(카드를 돌리고 앤티·블라인드를 엔진 칩에서 뺀다). seats는 이번 판에 앉은 사람, stacks는 그 잔액이다. */
	protected abstract R deal(Room room, List<SeatRow> seats, List<Long> stacks, CardStack deck);

	/** 판을 열 때 칩이 있는 사람만 남긴다(앤티·블라인드를 낼 수 있는지). */
	protected abstract boolean canPlay(long balance);

	/** 마감이 지난 판을 엔진에서 시간 초과로 처리하고 시간 초과된 좌석을 hand.timedOut에 더한다. */
	protected abstract void timeout(Hand<R> hand);

	/** 나가기를 예약한 사람이 할 차례면 바로 다이(폴드)시킨다. leaving은 그 사람들의 session_player_id다. */
	protected abstract void foldLeaving(Hand<R> hand, Set<Long> leaving);

	/** 이번 저장의 마감 시각을 몇 초 뒤로 다시 잡을지. null이면 그대로 둔다. */
	protected Integer resetSeconds(R round, Integer resetSeconds) {
		return resetSeconds;
	}

	/** 판에 참여한 사람이 판 도중에 나갈 때. 자기 차례 베팅이면 바로 다이(폴드)로 처리한다. */
	protected void onLeaveDuringHand(Room room, Hand<R> hand, int seat) {
		if (!hand.round.folded(seat) && hand.round.betting() && hand.round.actor() == seat) {
			afterChange(room, hand, game.betSeconds());
		}
	}

	protected abstract List<Long> returned(R round);

	protected abstract List<Long> payouts(R round);

	/** 팟을 하나라도 받은 엔진 좌석. */
	protected abstract Set<Integer> winners(R round);

	/** 팟과 받은 사람을 기록한다. */
	protected abstract void recordPots(Hand<R> hand);

	protected abstract String rulesSnapshot();

	/** 방 화면 응답. latest는 가장 최근 판(없으면 null)이다. */
	protected abstract V roomView(UUID requestId, Room current, Integer mySeatNo, List<SeatView> seats, Hand<R> latest,
			long viewerId, long balance);

	// --- 조회 ---

	@Transactional(readOnly = true)
	public RoomList rooms(long userId) {
		return new RoomList(poker.seatedRoomId(userId).orElse(null), poker.openRooms());
	}

	/** 방 상태 조회. 자리 비움으로 표시된 사람이 조회하면 돌아온 것으로 본다. */
	@Transactional
	public V room(long userId, long roomId) {
		Room room = poker.findRoom(roomId).orElseThrow(this::roomNotFound);
		List<SeatRow> seats = poker.seats(roomId);
		// 자리 비움을 풀 때만 방을 잠그고 다시 확인한다. 잠그지 않으면 다음 판 시작(자리 비운 사람 내보내기)과 겹쳐
		// 돌아온 사람이 남을지 나갈지가 그때그때 달랐다(2026-11-11 점검 ㉑). 보기만 할 때는 잠그지 않는다.
		boolean awayCleared = false;
		if (seats.stream().anyMatch(seat -> seat.userId() == userId && seat.away())) {
			room = poker.lockRoom(roomId).orElseThrow(this::roomNotFound);
			seats = poker.seats(roomId);
			for (SeatRow seat : seats) {
				if (seat.userId() == userId && seat.away()) {
					poker.setAway(seat.sessionPlayerId(), false);
					notifier.handChanged(roomId);
					awayCleared = true;
				}
			}
		}
		// 앉은 사람이 방 화면을 열면 활동으로 센다(오래 활동 없는 방 정리 기준).
		if (seats.stream().anyMatch(seat -> seat.userId() == userId)) {
			poker.touch(roomId);
		}
		// 자리 비움을 풀었으면 방·좌석을 다시 읽고, 아니면 방금 읽은 것으로 화면을 만든다.
		return awayCleared ? view(null, room, userId, null) : view(null, room, seats, userId, null);
	}

	// --- 방 ---

	@Transactional
	public V createRoom(long userId, CreateRoomRequest request) {
		String name = request.name() == null ? "" : request.name().strip();
		if (request.requestId() == null || name.isEmpty() || name.length() > 30) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId와 1~30자 방 이름이 필요합니다.");
		}
		String action = game.action("CREATE");
		String hash = RequestHash.of(action, "name=" + name);
		long balance = lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), action, hash, viewType);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		requireCanSit(userId, balance);

		long actionRequestId = requests.begin(userId, request.requestId(), action, hash);
		long roomId = poker.createRoom(name, userId);
		poker.addSeat(roomId, userId, 1);
		notifier.roomChanged(roomId);
		V response = view(request.requestId(), poker.findRoom(roomId).orElseThrow(), userId, null);
		requests.complete(actionRequestId, response);
		return response;
	}

	/** 판 사이에만 앉는 것은 아니다: 진행 중에 앉으면 다음 판부터 참여한다. */
	@Transactional
	public V join(long userId, long roomId, RoomRequest request) {
		requireRequestId(request.requestId());
		String action = game.action("JOIN");
		String hash = RequestHash.of(action, "room=" + roomId);
		Room room = poker.lockRoom(roomId).orElseThrow(this::roomNotFound);
		long balance = lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), action, hash, viewType);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		requireCanSit(userId, balance);
		List<SeatRow> seats = poker.seats(roomId);
		if (seats.size() >= game.maxSeats()) {
			throw ApiException.conflict("ROOM_FULL", "방이 가득 찼습니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), action, hash);
		int seatNo = 1;
		while (seatTaken(seats, seatNo)) {
			seatNo++;
		}
		poker.addSeat(roomId, userId, seatNo);
		// 첫 판은 방장이 시작한다. 이미 판을 한 방에서 혼자 기다리던 사람이 있으면 다음 판을 예약한다.
		if (seats.size() + 1 >= game.minSeats() && room.nextHandAt() == null
				&& sessions.inProgressRoundId(roomId).isEmpty() && sessions.lastRoundNo(roomId) > 0) {
			poker.scheduleNextHand(roomId, game.nextHandSeconds());
		}
		notifier.roomChanged(roomId);
		V response = view(request.requestId(), room, userId, null);
		requests.complete(actionRequestId, response);
		return response;
	}

	/**
	 * 판 도중이면 그 판은 자기 차례에 다이(폴드)로 처리하고 판이 끝나면 자리를 비운다. 이미 다이했어도 판이 끝날 때 일어나고,
	 * 판 밖이면 바로 일어난다.
	 */
	@Transactional
	public V leave(long userId, long roomId, RoomRequest request) {
		requireRequestId(request.requestId());
		String action = game.action("LEAVE");
		String hash = RequestHash.of(action, "room=" + roomId);
		Room room = poker.lockRoom(roomId).orElseThrow(this::roomNotFound);
		Hand<R> hand = sessions.inProgressRoundId(roomId)
				.map(id -> load(sessions.lockRound(id).orElseThrow()))
				.orElse(null);
		lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), action, hash, viewType);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		List<SeatRow> seats = poker.seats(roomId);
		SeatRow mine = seats.stream()
				.filter(seat -> seat.userId() == userId)
				.findFirst()
				.orElseThrow(() -> ApiException.conflict("NOT_SEATED", "이 방에 앉아 있지 않습니다."));

		long actionRequestId = requests.begin(userId, request.requestId(), action, hash);
		int seat = hand == null ? -1 : hand.seatOf(userId);
		// 다이했어도 이 판에 참여했으면 판이 끝날 때까지 자리를 지킨다. 바로 일어나면 다른 게임을 시작해 잔액이 바뀌고,
		// 정산 때 잔액이 엔진 칩과 어긋나 판이 끝나지 않는다.
		if (seat >= 0) {
			poker.markLeaveAfterHand(mine.sessionPlayerId());
			onLeaveDuringHand(room, hand, seat);
		}
		else {
			removeSeat(room, mine, new ArrayList<>(seats));
		}
		notifier.handChanged(roomId);
		V response = view(request.requestId(), poker.findRoom(roomId).orElse(room), userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	/** 방장이 첫 판(또는 기다리던 다음 판)을 바로 시작한다. */
	@Transactional
	public V start(long userId, long roomId, RoomRequest request) {
		requireRequestId(request.requestId());
		String action = game.action("START");
		String hash = RequestHash.of(action, "room=" + roomId);
		Room room = poker.lockRoom(roomId).orElseThrow(this::roomNotFound);
		lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), action, hash, viewType);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		if (room.hostUserId() != userId) {
			throw ApiException.conflict("NOT_HOST", "방장만 판을 시작할 수 있습니다.");
		}
		if (sessions.inProgressRoundId(roomId).isPresent()) {
			throw ApiException.conflict("HAND_IN_PROGRESS", "이미 판이 진행 중입니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), action, hash);
		Hand<R> hand = startHand(room);
		if (hand == null) {
			throw ApiException.conflict("NOT_ENOUGH_PLAYERS", "칩이 있는 사람이 2명 이상 앉아 있어야 시작할 수 있습니다.");
		}
		V response = view(request.requestId(), poker.findRoom(roomId).orElse(room), userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	// --- 서버 시간 처리 ---

	/** 마감이 지난 판을 시간 초과로 처리한다. 그사이 다른 요청이 처리했으면 아무것도 하지 않는다. */
	@Transactional
	public void timeoutRound(long roundId) {
		var found = sessions.findRound(roundId);
		if (found.isEmpty()) {
			return;
		}
		Room room = poker.lockRoom(found.get().sessionId()).orElse(null);
		GameSessionRepository.Round row = sessions.lockRound(roundId).orElseThrow();
		if (room == null || !"IN_PROGRESS".equals(row.status()) || !poker.isDue(roundId)) {
			return;
		}
		Hand<R> hand = load(row);
		timeout(hand);
		afterChange(room, hand, game.betSeconds());
		notifier.handChanged(room.id());
	}

	/** 예약 시각이 지난 방의 다음 판을 시작한다. 사람이 모자라면 예약만 지운다. */
	@Transactional
	public void startDueHand(long roomId) {
		Room room = poker.lockRoom(roomId).orElse(null);
		if (room == null || !poker.isNextHandDue(roomId)) {
			return;
		}
		poker.scheduleNextHand(roomId, null);
		if (sessions.inProgressRoundId(roomId).isEmpty()) {
			startHand(room);
		}
		notifier.handChanged(roomId);
	}

	/**
	 * 진행 중인 판도 예약된 판도 없이 game.idleRoomMinutes분 넘게 활동이 없는 방의 자리를 모두 비우고 닫는다(2026-11-11 점검 ③).
	 * 첫 판을 시작하지 않은 방·혼자 남은 방은 서버가 처리할 일이 없어 영원히 남았고, 앉은 사람은 다른 게임이 막혔다.
	 * 칩은 판 밖에서는 잔액에 그대로 있으므로 자리만 비우면 된다.
	 */
	@Transactional
	public void closeIdleRoom(long roomId) {
		Room room = poker.lockRoom(roomId).orElse(null);
		if (room == null || !poker.isIdle(roomId, game.idleRoomMinutes())) {
			return;
		}
		List<SeatRow> seats = new ArrayList<>(poker.seats(roomId));
		for (SeatRow seat : List.copyOf(seats)) {
			room = removeSeat(room, seat, seats);
		}
		poker.closeRoom(roomId);
		notifier.roomChanged(roomId);
	}

	// --- 내부 처리 ---

	/**
	 * 자리 비움·나가기 예약·앤티(블라인드)를 낼 수 없는 사람을 먼저 일으킨 뒤 남은 사람이 2명 이상이면 판을 연다.
	 * 앤티·블라인드는 서버가 만든 요청(game.dealAction)으로 내고, 모두 이 판의 베팅 행을 하나씩 갖는다.
	 * 연 판을 돌려주고, 사람이 모자라면 null이다.
	 */
	private Hand<R> startHand(Room room) {
		List<SeatRow> seats = new ArrayList<>(poker.seats(room.id()));
		for (SeatRow seat : List.copyOf(seats)) {
			if (seat.away() || seat.leaveAfterHand()) {
				room = removeSeat(room, seat, seats);
			}
		}
		Map<Long, Long> balances = lockUsers(seats.stream().map(SeatRow::userId).toList());
		for (SeatRow seat : List.copyOf(seats)) {
			if (!canPlay(balances.get(seat.userId()))) {
				room = removeSeat(room, seat, seats);
			}
		}
		if (seats.size() < game.minSeats()) {
			poker.scheduleNextHand(room.id(), null);
			return null;
		}

		int roundNo = sessions.lastRoundNo(room.id()) + 1;
		long roundId = sessions.createRound(room.id(), roundNo, rulesSnapshot());
		List<Player> players = new ArrayList<>();
		List<Long> stacks = new ArrayList<>();
		for (SeatRow seat : seats) {
			players.add(new Player(seat.sessionPlayerId(), seat.userId(), seat.seatNo()));
			stacks.add(balances.get(seat.userId()));
		}
		CardStack deck = new CardStack(newDeck());
		R round = deal(room, seats, stacks, deck);
		for (int i = 0; i < players.size(); i++) {
			Player player = players.get(i);
			long put = round.contributed(i);
			long betId = poker.insertBet(roundId, player.sessionPlayerId(), put);
			if (put > 0) {
				long actionRequestId = requests.begin(player.userId(), UUID.randomUUID(), game.dealAction(),
						RequestHash.of(game.dealAction(), "round=" + roundId));
				long after = balances.get(player.userId()) - put;
				users.updateBalance(player.userId(), after);
				transactions.insert(player.userId(), actionRequestId, betId, ChipTransactionType.POT_DEBIT, -put, after);
				requests.complete(actionRequestId, Map.of("roundId", roundId));
			}
		}
		Hand<R> hand = hand(new GameSessionRepository.Round(roundId, room.id(), roundNo, "IN_PROGRESS", 0),
				new Stored<>(state(round), deck.remaining(), players, Set.of()), null);
		hand.deadline = poker.insertRound(roundId, hand.round.phase(), json(hand), game.firstSeconds());
		poker.scheduleNextHand(room.id(), null);
		notifier.roomChanged(room.id());
		// 블라인드만으로 모두 올인이면(홀덤) 바로 끝난다.
		if (hand.round.settled()) {
			settle(room, hand, seats);
		}
		return hand;
	}

	/**
	 * 엔진이 바뀐 뒤 공통 처리. 나가기를 예약한 사람의 차례면 바로 다이(폴드)시키고, 판이 끝났으면 정산하며,
	 * 아니면 상태를 저장하고 판 버전을 올린다. resetSeconds가 null이면 마감 시각을 그대로 둔다.
	 */
	protected final void afterChange(Room room, Hand<R> hand, Integer resetSeconds) {
		List<SeatRow> seats = poker.seats(room.id());
		Set<Long> leaving = new TreeSet<>();
		for (SeatRow seat : seats) {
			if (seat.leaveAfterHand()) {
				leaving.add(seat.sessionPlayerId());
			}
		}
		foldLeaving(hand, leaving);
		if (hand.round.settled()) {
			settle(room, hand, seats);
			return;
		}
		hand.deadline = poker.updateRound(hand.row.id(), hand.round.phase(), json(hand),
				resetSeconds(hand.round, resetSeconds));
		sessions.bumpVersion(hand.row.id());
		hand.bumped("IN_PROGRESS");
	}

	/**
	 * 받지 않은 베팅 반환(POT_RETURN)과 팟 지급(SETTLEMENT)을 사용자마다 서버가 만든 정산 요청에 기록한다.
	 * 지급 0은 거래를 만들지 않는다. 판이 끝나면 나가기 예약자는 일어나고, 시간 초과된 사람은 자리 비움이 된다.
	 * 잔액은 사람마다 마지막 값으로 한 번만 쓰고, 거래 두 줄의 balance_after는 각 단계의 값을 남긴다. seats는 지금 앉은 좌석이다.
	 */
	private void settle(Room room, Hand<R> hand, List<SeatRow> seats) {
		long roundId = hand.row.id();
		R round = hand.round;
		String action = game.action("SETTLE");
		Map<Long, PokerTableRepository.Bet> bets = poker.bets(roundId);
		Map<Long, Long> balances = lockUsers(hand.players.stream().map(Player::userId).toList());
		Set<Integer> winners = winners(round);
		List<Long> returns = returned(round);
		List<Long> payouts = payouts(round);

		for (int seat = 0; seat < hand.players.size(); seat++) {
			Player player = hand.players.get(seat);
			PokerTableRepository.Bet bet = bets.get(player.sessionPlayerId());
			long returned = returns.get(seat);
			long payout = payouts.get(seat);
			poker.settleBet(bet.id(), winners.contains(seat) ? "WIN" : "LOSE", payout);
			long balance = balances.get(player.userId());
			if (payout > 0) {
				long actionRequestId = requests.begin(player.userId(), UUID.randomUUID(), action,
						RequestHash.of(action, "round=" + roundId));
				// 잔액은 마지막 값으로 한 번만 쓰고, 거래 두 줄의 balance_after는 단계마다의 값을 남긴다.
				long afterReturn = returned > 0 ? balance + returned : balance;
				long afterPayout = payout > returned ? afterReturn + payout - returned : afterReturn;
				users.updateBalance(player.userId(), afterPayout);
				if (returned > 0) {
					transactions.insert(player.userId(), actionRequestId, bet.id(), ChipTransactionType.POT_RETURN,
							returned, afterReturn);
				}
				if (payout > returned) {
					transactions.insert(player.userId(), actionRequestId, bet.id(), ChipTransactionType.SETTLEMENT,
							payout - returned, afterPayout);
				}
				balance = afterPayout;
				requests.complete(actionRequestId, Map.of("roundId", roundId, "payout", payout));
			}
			if (balance != round.stack(seat)) {
				throw new IllegalStateException("balance " + balance + " differs from stack " + round.stack(seat));
			}
		}
		recordPots(hand);
		sessions.settleRound(roundId);
		hand.bumped("SETTLED");
		hand.deadline = poker.updateRound(roundId, round.phase(), json(hand), null);

		List<SeatRow> remaining = new ArrayList<>(seats);
		for (SeatRow seat : seats) {
			int engineSeat = -1;
			for (int i = 0; i < hand.players.size(); i++) {
				if (hand.players.get(i).sessionPlayerId() == seat.sessionPlayerId()) {
					engineSeat = i;
				}
			}
			if (seat.leaveAfterHand()) {
				room = removeSeat(room, seat, remaining);
			}
			else if (hand.timedOut.contains(engineSeat)) {
				poker.setAway(seat.sessionPlayerId(), true);
			}
		}
		poker.scheduleNextHand(room.id(), remaining.size() >= game.minSeats() ? game.nextHandSeconds() : null);
		notifier.roomChanged(room.id());
	}

	/**
	 * 자리를 비우고, 방장이면 가장 먼저 앉은 사람에게 넘기며, 아무도 없으면 방을 닫는다.
	 * seats는 방 잠금을 잡은 뒤 읽은 지금 앉은 좌석이고 여기서 뺀다. 방장이 바뀌면 바뀐 방을 돌려준다(다시 읽지 않기 위해).
	 */
	private Room removeSeat(Room room, SeatRow seat, List<SeatRow> seats) {
		poker.leaveSeat(seat.sessionPlayerId());
		seats.removeIf(other -> other.sessionPlayerId() == seat.sessionPlayerId());
		notifier.roomChanged(room.id());
		if (seats.isEmpty()) {
			poker.closeRoom(room.id());
			return room;
		}
		if (room.hostUserId() == seat.userId()) {
			SeatRow earliest = seats.stream()
					.min((a, b) -> Long.compare(a.sessionPlayerId(), b.sessionPlayerId()))
					.orElseThrow();
			poker.setHost(room.id(), earliest.userId());
			room = room.withHost(earliest.userId());
		}
		if (seats.size() < game.minSeats()) {
			poker.scheduleNextHand(room.id(), null);
		}
		return room;
	}

	/** 행동 한 번의 칩을 잔액에서 빼고 이 판의 베팅에 더한다. */
	protected final void debit(long userId, long actionRequestId, long betId, long amount, long balance) {
		long after = balance - amount;
		users.updateBalance(userId, after);
		poker.addStake(betId, amount);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.POT_DEBIT, -amount, after);
	}

	/** 포커 방(세븐 포커·홀덤·하이로우)에는 한 곳에만 앉고, 다른 게임이 진행 중이면 앉을 수 없다. */
	private void requireCanSit(long userId, long balance) {
		if (sessions.seatedAtPokerTable(userId)) {
			throw ApiException.conflict("ALREADY_SEATED", "이미 포커 방(세븐 포커·홀덤·하이로우)에 앉아 있습니다.");
		}
		if (sessions.hasUnsettledBet(userId)) {
			throw ApiException.conflict("GAME_IN_PROGRESS", "진행 중인 다른 게임을 먼저 끝내 주세요.");
		}
		if (balance < game.minBuyIn()) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", game.insufficientBalanceMessage());
		}
	}

	/** 잠금 순서의 첫 단계: 판이 속한 방을 잠근다. */
	protected final Room lockRoomOf(long roundId) {
		GameSessionRepository.Round found = sessions.findRound(roundId).orElseThrow(this::roundNotFound);
		return poker.lockRoom(found.sessionId()).orElseThrow(this::roundNotFound);
	}

	/** 잠금 순서의 둘째 단계. */
	protected final GameSessionRepository.Round lockRound(long roundId) {
		return sessions.lockRound(roundId).orElseThrow(this::roundNotFound);
	}

	protected final Hand<R> requireInProgress(GameSessionRepository.Round row) {
		if (!"IN_PROGRESS".equals(row.status())) {
			throw ApiException.conflict("ROUND_FINISHED", "이미 끝난 판입니다.");
		}
		return load(row);
	}

	protected static int requireSeat(Hand<?> hand, long userId) {
		int seat = hand.seatOf(userId);
		if (seat < 0) {
			throw ApiException.conflict("NOT_IN_HAND", "이 판에 참여하고 있지 않습니다.");
		}
		return seat;
	}

	protected final long lockUser(long userId) {
		return users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
	}

	/** 여러 사용자를 id 순으로 잠그고 잔액을 돌려준다. */
	private Map<Long, Long> lockUsers(Collection<Long> userIds) {
		Map<Long, Long> balances = new TreeMap<>();
		for (long userId : new TreeSet<>(userIds)) {
			balances.put(userId, lockUser(userId));
		}
		return balances;
	}

	private static boolean seatTaken(List<SeatRow> seats, int seatNo) {
		return seats.stream().anyMatch(seat -> seat.seatNo() == seatNo);
	}

	/** 같은 요청 ID로 이미 처리했으면 그 응답. */
	protected final java.util.Optional<V> replay(long userId, UUID requestId, String action, String hash) {
		return requests.replay(userId, requestId, action, hash, viewType);
	}

	// --- 화면 정보 ---

	/** hand는 이 요청에서 다룬 가장 최근 판이다. null이면 DB에서 가장 최근 판을 읽는다. */
	protected final V view(UUID requestId, Room room, long viewerId, Hand<R> hand) {
		return view(requestId, poker.findRoom(room.id()).orElse(room), poker.seats(room.id()), viewerId, hand);
	}

	/** current·seats는 방금 읽은 방과 지금 앉은 좌석이다. */
	private V view(UUID requestId, Room current, List<SeatRow> seats, long viewerId, Hand<R> hand) {
		List<SeatView> seatViews = seats.stream()
				.map(seat -> new SeatView(seat.seatNo(), seat.userId(), seat.nickname(),
						seat.userId() == current.hostUserId(), seat.away(), seat.leaveAfterHand(), seat.avatar(), seat.nameFrame(), seat.nameColor()))
				.toList();
		Integer mySeatNo = seats.stream()
				.filter(seat -> seat.userId() == viewerId)
				.map(SeatRow::seatNo)
				.findFirst()
				.orElse(null);
		Hand<R> latest = hand != null ? hand
				: poker.latestRound(current.id())
						.map(found -> hand(
								new GameSessionRepository.Round(found.id(), current.id(), found.roundNo(), found.status(),
										found.version()),
								readStored(found.state().state()), found.state().deadline()))
						.orElse(null);
		long balance = users.findBalance(viewerId).orElseThrow(ChipService::userNotFound);
		return roomView(requestId, current, mySeatNo, seatViews, latest, viewerId, balance);
	}

	// --- 저장 ---

	private Hand<R> hand(GameSessionRepository.Round row, Stored<S> stored, Instant deadline) {
		return new Hand<>(row, stored.players(), restore(stored.round()), stored.deck(), stored.timedOut(), deadline);
	}

	protected final Hand<R> load(GameSessionRepository.Round row) {
		PokerTableRepository.RoundState state = poker.roundState(row.id()).orElseThrow(this::roundNotFound);
		return hand(row, readStored(state.state()), state.deadline());
	}

	private Stored<S> readStored(String json) {
		return mapper.readValue(json, storedType);
	}

	/** 끝난 판은 다시 카드를 받지 않으므로 남은 덱을 저장하지 않는다. */
	private String json(Hand<R> hand) {
		List<Card> remaining = hand.round.settled() ? List.of() : hand.deck.remaining();
		return mapper.writeValueAsString(new Stored<>(state(hand.round), remaining, hand.players, hand.timedOut));
	}

	protected static void requireRequestId(UUID requestId) {
		if (requestId == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
		}
	}

	private ApiException roomNotFound() {
		return ApiException.notFound("ROOM_NOT_FOUND", game.name() + " 방을 찾을 수 없습니다.");
	}

	protected final ApiException roundNotFound() {
		return ApiException.notFound("ROUND_NOT_FOUND", game.name() + " 판을 찾을 수 없습니다.");
	}
}
