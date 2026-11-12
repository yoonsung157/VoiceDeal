package com.voicedeal.hilo;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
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
import com.voicedeal.sevenpoker.PokerHand;
import com.voicedeal.sevenpoker.SevenPokerAction;
import com.voicedeal.sevenpoker.SevenPokerNotifier;
import com.voicedeal.sevenpoker.SevenPokerRules;
import com.voicedeal.hilo.HiLoRepository.Room;
import com.voicedeal.hilo.HiLoRepository.SeatRow;
import com.voicedeal.user.UserRepository;

import tools.jackson.databind.ObjectMapper;

/**
 * 하이로우 방과 판. 방·베팅·정산 기록은 세븐 포커와 같고, 히든 베팅 뒤 선언(하이·로우·스윙)을 받는다.
 * 알림은 세븐 포커 WebSocket을 함께 쓴다(방 번호는 게임과 상관없이 겹치지 않음).
 * 칩은 잔액에서 바로 쓰고(앤티·베팅마다 POT_DEBIT), 정산 때 받지 않은 베팅(POT_RETURN)과 팟(SETTLEMENT)을 넣는다.
 * 잠금 순서는 방 → 판 → 관련 사용자(id 순)다. 한 행동의 정산이 여러 사람 잔액을 바꾸므로 다른 게임과 달리 방을 먼저 잠근다.
 * 같은 방의 모든 쓰기는 방 잠금으로 직렬화되고, 한 사용자는 한 방에만 앉을 수 있다.
 * 앤티·정산처럼 사람이 보낸 요청이 아닌 칩 이동은 사용자마다 서버가 요청 기록을 만들어 거래를 그 사용자의 요청에 연결한다.
 * 시간 초과와 다음 판 자동 시작은 {@link HiLoScheduler}가 1초마다 부른다.
 */
@Service
@Profile("!skeleton")
public class HiLoService {

	static final String GAME_TYPE = "HILO";
	static final String ACTION_CREATE = "HILO_CREATE";
	static final String ACTION_JOIN = "HILO_JOIN";
	static final String ACTION_LEAVE = "HILO_LEAVE";
	static final String ACTION_START = "HILO_START";
	static final String ACTION_CHOICE = "HILO_CHOICE";
	static final String ACTION_DECLARE = "HILO_DECLARE";
	/** 선언 제한 시간(모두 동시에). */
	static final int DECLARE_SECONDS = 15;
	static final String ACTION_PLAY = "HILO_ACTION";
	static final String ACTION_ANTE = "HILO_ANTE";
	static final String ACTION_SETTLE = "HILO_SETTLE";
	/** 판이 끝나고 다음 판을 자동으로 시작하기까지의 시간. */
	static final int NEXT_HAND_SECONDS = 5;
	static final int RULES_VERSION = 1;

	public record CreateRoomRequest(UUID requestId, String name) {
	}

	/** 들어가기·나가기·첫 판 시작. */
	public record RoomRequest(UUID requestId) {
	}

	/** 처음 받은 4장(0~3) 중 버릴 카드와 공개할 카드. */
	public record ChoiceRequest(UUID requestId, Integer discard, Integer open) {
	}

	/** expectedVersion은 클라이언트가 마지막으로 받은 판 버전이다. */
	public record ActionRequest(UUID requestId, SevenPokerAction action, Long expectedVersion) {
	}

	/** 히든 베팅 뒤 하이·로우·스윙 선언. */
	public record DeclareRequest(UUID requestId, Declaration declaration) {
	}

	/** myRoomId는 지금 앉아 있는 방(없으면 null). */
	public record RoomList(Long myRoomId, List<HiLoRepository.RoomSummary> rooms) {
	}

	/** avatar는 그 회원이 착용한 상점 캐릭터 ID(같은 테이블 모두에게 보임). */
	public record SeatView(int seatNo, long userId, String nickname, boolean host, boolean away, boolean leaving, String avatar, String nameFrame, String nameColor) {
	}

	/**
	 * 판에 참여한 사람. downCards는 보는 사람에게 보이는 숨은 카드만 담는다(본인, 끝까지 간 판의 남은 사람).
	 * handName·lowName은 모든 카드가 보일 때의 하이 족보·로우 이름(로우가 없으면 null), openHandName은 공개 카드만의 족보다.
	 * declared는 선언했는지(선언 중에도 모두에게 보임), declaration은 본인 것이거나 정산 뒤에만 채운다. payout은 정산 뒤에만 채운다.
	 */
	public record PlayerView(int seatNo, long userId, long stack, long streetBet, long contributed, boolean folded,
			List<Card> upCards, int downCount, List<Card> downCards, boolean chosen, String handName, String lowName,
			String openHandName, boolean declared, Declaration declaration, Long payout) {
	}

	/** 팟 하나를 받은 몫. side는 HIGH·LOW·ALL이다. */
	public record ShareView(int seatNo, String side, long amount) {
	}

	public record PotView(long amount, long fee, List<ShareView> shares) {
	}

	/** myActions는 보는 사람이 지금 할 수 있는 행동과 실제로 낼 칩이다(차례가 아니면 비어 있음). */
	public record HandView(long roundId, int roundNo, long version, HiLoRound.Phase phase, int street,
			Integer actorSeatNo, Instant deadlineAt, long pot, long currentBet, int raises, List<PlayerView> players,
			Map<SevenPokerAction, Long> myActions, boolean showdown, List<PotView> pots) {
	}

	/** hand는 가장 최근 판(진행 중이거나 막 끝난 판). 없으면 null. mySeatNo는 앉아 있지 않으면 null. */
	public record RoomView(UUID requestId, long roomId, String name, long hostUserId, Integer mySeatNo,
			List<SeatView> seats, Instant nextHandAt, HandView hand, long balance) {
	}

	/** 엔진 좌석 번호 순서의 판 참여자. */
	record Player(long sessionPlayerId, long userId, int seatNo) {
	}

	/** hilo_rounds.state에 저장하는 서버 전용 상태. timedOut은 이 판에서 시간 초과된 엔진 좌석이다. */
	record Stored(HiLoRound.State round, List<Card> deck, List<Player> players, Set<Integer> timedOut) {
	}

	/**
	 * 한 요청 안에서 다루는 판. row(상태·버전)와 deadline은 이 요청에서 저장한 대로 따라가므로, 응답을 만들 때 DB에서 다시 읽지 않는다.
	 */
	private static final class Hand {
		GameSessionRepository.Round row;
		Instant deadline;
		final List<Player> players;
		final HiLoRound round;
		final CardStack deck;
		final Set<Integer> timedOut;

		Hand(GameSessionRepository.Round row, Stored stored, Instant deadline) {
			this.row = row;
			this.deadline = deadline;
			this.players = stored.players();
			this.round = HiLoRound.restore(stored.round());
			this.deck = new CardStack(stored.deck());
			this.timedOut = new TreeSet<>(stored.timedOut());
		}

		/** game_rounds의 버전을 하나 올린 것(bumpVersion·settleRound)을 따라간다. */
		void bumped(String status) {
			row = new GameSessionRepository.Round(row.id(), row.sessionId(), row.roundNo(), status, row.version() + 1);
		}

		int seatOf(long userId) {
			for (int i = 0; i < players.size(); i++) {
				if (players.get(i).userId() == userId) {
					return i;
				}
			}
			return -1;
		}
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final HiLoRepository poker;
	private final ChipTransactionRepository transactions;
	private final HiLoDeckFactory decks;
	private final ObjectMapper mapper;
	private final SevenPokerNotifier notifier;

	public HiLoService(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			HiLoRepository poker, ChipTransactionRepository transactions, HiLoDeckFactory decks,
			ObjectMapper mapper, SevenPokerNotifier notifier) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.poker = poker;
		this.transactions = transactions;
		this.decks = decks;
		this.mapper = mapper;
		this.notifier = notifier;
	}

	// --- 조회 ---

	@Transactional(readOnly = true)
	public RoomList rooms(long userId) {
		return new RoomList(poker.seatedRoomId(userId).orElse(null), poker.openRooms());
	}

	/** 방 상태 조회. 자리 비움으로 표시된 사람이 조회하면 돌아온 것으로 본다. */
	@Transactional
	public RoomView room(long userId, long roomId) {
		Room room = poker.findRoom(roomId).orElseThrow(HiLoService::roomNotFound);
		List<SeatRow> seats = poker.seats(roomId);
		// 자리 비움을 풀 때만 방을 잠그고 다시 확인한다(다음 판 시작과 겹치지 않게, 2026-11-11 점검 ㉑).
		boolean awayCleared = false;
		if (seats.stream().anyMatch(seat -> seat.userId() == userId && seat.away())) {
			room = poker.lockRoom(roomId).orElseThrow(HiLoService::roomNotFound);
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
	public RoomView createRoom(long userId, CreateRoomRequest request) {
		String name = request.name() == null ? "" : request.name().strip();
		if (request.requestId() == null || name.isEmpty() || name.length() > 30) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId와 1~30자 방 이름이 필요합니다.");
		}
		String hash = RequestHash.of(ACTION_CREATE, "name=" + name);
		long balance = lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), ACTION_CREATE, hash, RoomView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		requireCanSit(userId, balance);

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_CREATE, hash);
		long roomId = poker.createRoom(name, userId);
		poker.addSeat(roomId, userId, 1);
		notifier.roomChanged(roomId);
		RoomView response = view(request.requestId(), poker.findRoom(roomId).orElseThrow(), userId, null);
		requests.complete(actionRequestId, response);
		return response;
	}

	/** 판 사이에만 앉는 것은 아니다: 진행 중에 앉으면 다음 판부터 참여한다. */
	@Transactional
	public RoomView join(long userId, long roomId, RoomRequest request) {
		requireRequestId(request.requestId());
		String hash = RequestHash.of(ACTION_JOIN, "room=" + roomId);
		Room room = poker.lockRoom(roomId).orElseThrow(HiLoService::roomNotFound);
		long balance = lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), ACTION_JOIN, hash, RoomView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		requireCanSit(userId, balance);
		List<SeatRow> seats = poker.seats(roomId);
		if (seats.size() >= SevenPokerRules.MAX_SEATS) {
			throw ApiException.conflict("ROOM_FULL", "방이 가득 찼습니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_JOIN, hash);
		int seatNo = 1;
		while (seatTaken(seats, seatNo)) {
			seatNo++;
		}
		poker.addSeat(roomId, userId, seatNo);
		// 첫 판은 방장이 시작한다. 이미 판을 한 방에서 혼자 기다리던 사람이 있으면 다음 판을 예약한다.
		if (seats.size() + 1 >= SevenPokerRules.MIN_SEATS && room.nextHandAt() == null
				&& sessions.inProgressRoundId(roomId).isEmpty() && sessions.lastRoundNo(roomId) > 0) {
			poker.scheduleNextHand(roomId, NEXT_HAND_SECONDS);
		}
		notifier.roomChanged(roomId);
		RoomView response = view(request.requestId(), room, userId, null);
		requests.complete(actionRequestId, response);
		return response;
	}

	/** 판 도중이면 그 판은 자기 차례에 다이로 처리하고 판이 끝나면 자리를 비운다. 이미 다이했어도 판이 끝날 때 일어나고, 판 밖이면 바로 일어난다. */
	@Transactional
	public RoomView leave(long userId, long roomId, RoomRequest request) {
		requireRequestId(request.requestId());
		String hash = RequestHash.of(ACTION_LEAVE, "room=" + roomId);
		Room room = poker.lockRoom(roomId).orElseThrow(HiLoService::roomNotFound);
		Hand hand = sessions.inProgressRoundId(roomId)
				.map(id -> load(sessions.lockRound(id).orElseThrow()))
				.orElse(null);
		lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), ACTION_LEAVE, hash, RoomView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		List<SeatRow> seats = poker.seats(roomId);
		SeatRow mine = seats.stream()
				.filter(seat -> seat.userId() == userId)
				.findFirst()
				.orElseThrow(() -> ApiException.conflict("NOT_SEATED", "이 방에 앉아 있지 않습니다."));

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_LEAVE, hash);
		int seat = hand == null ? -1 : hand.seatOf(userId);
		// 다이했어도 이 판에 참여했으면 판이 끝날 때까지 자리를 지킨다. 바로 일어나면 다른 게임을 시작해 잔액이 바뀌고,
		// 정산 때 잔액이 엔진 칩과 어긋나 판이 끝나지 않는다.
		if (seat >= 0) {
			poker.markLeaveAfterHand(mine.sessionPlayerId());
			if (!hand.round.folded(seat) && hand.round.phase() == HiLoRound.Phase.BETTING && hand.round.actor() == seat) {
				afterChange(room, hand, SevenPokerRules.BET_SECONDS);
			}
			// 선언 단계에 나가면 바로 하이로 선언해 둔다. 예전에는 다른 사람이 선언하거나 시간이 끝날 때까지
			// 모두가 기다렸다(2026-11-11 점검 ㉑). 마지막 선언이면 판이 바로 정산된다.
			else if (!hand.round.folded(seat) && hand.round.phase() == HiLoRound.Phase.DECLARE && !hand.round.hasDeclared(seat)) {
				afterChange(room, hand, null);
			}
		}
		else {
			removeSeat(room, mine, new ArrayList<>(seats));
		}
		notifier.handChanged(roomId);
		RoomView response = view(request.requestId(), poker.findRoom(roomId).orElse(room), userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	/** 방장이 첫 판(또는 기다리던 다음 판)을 바로 시작한다. */
	@Transactional
	public RoomView start(long userId, long roomId, RoomRequest request) {
		requireRequestId(request.requestId());
		String hash = RequestHash.of(ACTION_START, "room=" + roomId);
		Room room = poker.lockRoom(roomId).orElseThrow(HiLoService::roomNotFound);
		lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), ACTION_START, hash, RoomView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		if (room.hostUserId() != userId) {
			throw ApiException.conflict("NOT_HOST", "방장만 판을 시작할 수 있습니다.");
		}
		if (sessions.inProgressRoundId(roomId).isPresent()) {
			throw ApiException.conflict("HAND_IN_PROGRESS", "이미 판이 진행 중입니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_START, hash);
		Hand hand = startHand(room);
		if (hand == null) {
			throw ApiException.conflict("NOT_ENOUGH_PLAYERS", "칩이 있는 사람이 2명 이상 앉아 있어야 시작할 수 있습니다.");
		}
		RoomView response = view(request.requestId(), poker.findRoom(roomId).orElse(room), userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	// --- 판 ---

	@Transactional
	public RoomView choose(long userId, long roundId, ChoiceRequest request) {
		requireRequestId(request.requestId());
		Integer discard = request.discard();
		Integer open = request.open();
		if (discard == null || open == null || discard < 0 || open < 0 || discard >= SevenPokerRules.FIRST_CARDS
				|| open >= SevenPokerRules.FIRST_CARDS || discard.equals(open)) {
			throw ApiException.badRequest("INVALID_CHOICE", "버릴 카드와 공개할 카드를 0~3 중 서로 다르게 골라 주세요.");
		}
		String hash = RequestHash.of(ACTION_CHOICE, "round=" + roundId, "discard=" + discard, "open=" + open);
		Room room = lockRoomOf(roundId);
		GameSessionRepository.Round row = sessions.lockRound(roundId).orElseThrow(HiLoService::roundNotFound);
		lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), ACTION_CHOICE, hash, RoomView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Hand hand = requireInProgress(row);
		int seat = requireSeat(hand, userId);
		if (hand.round.phase() != HiLoRound.Phase.CHOICE) {
			throw ApiException.conflict("CHOICE_CLOSED", "카드를 고르는 시간이 끝났습니다.");
		}
		if (hand.round.hasChosen(seat)) {
			throw ApiException.conflict("ALREADY_CHOSEN", "이미 카드를 골랐습니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_CHOICE, hash);
		hand.timedOut.remove(seat);
		hand.round.choose(seat, discard, open, hand.deck);
		// 초이스 마감은 모두에게 같다. 모두 골라 베팅이 시작될 때만 차례 마감을 새로 잡는다.
		afterChange(room, hand,
				hand.round.phase() == HiLoRound.Phase.CHOICE ? null : SevenPokerRules.BET_SECONDS);
		notifier.handChanged(room.id());
		RoomView response = view(request.requestId(), room, userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	@Transactional
	public RoomView act(long userId, long roundId, ActionRequest request) {
		requireRequestId(request.requestId());
		if (request.action() == null || request.expectedVersion() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, action, expectedVersion이 필요합니다.");
		}
		SevenPokerAction action = request.action();
		String hash = RequestHash.of(ACTION_PLAY, "round=" + roundId, "action=" + action,
				"expectedVersion=" + request.expectedVersion());
		Room room = lockRoomOf(roundId);
		GameSessionRepository.Round row = sessions.lockRound(roundId).orElseThrow(HiLoService::roundNotFound);
		long balance = lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), ACTION_PLAY, hash, RoomView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Hand hand = requireInProgress(row);
		if (row.version() != request.expectedVersion()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}
		int seat = requireSeat(hand, userId);
		if (!hand.round.allowedActions(seat).contains(action)) {
			throw ApiException.conflict("ACTION_NOT_ALLOWED", "지금은 할 수 없는 행동입니다.");
		}
		long put = hand.round.amountFor(seat, action);
		if (balance < put) {
			throw new IllegalStateException("balance " + balance + " below engine stack for user " + userId);
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_PLAY, hash);
		if (put > 0) {
			long betId = poker.bets(roundId).get(hand.players.get(seat).sessionPlayerId()).id();
			debit(userId, actionRequestId, betId, put, balance);
		}
		hand.timedOut.remove(seat);
		hand.round.act(seat, action, hand.deck);
		afterChange(room, hand, SevenPokerRules.BET_SECONDS);
		notifier.handChanged(room.id());
		RoomView response = view(request.requestId(), room, userId, hand);
		requests.complete(actionRequestId, response);
		return response;
	}

	/** 히든 베팅 뒤 선언. 모두 동시에 고르고, 모두 고르면 바로 정산한다. 로우·스윙은 로우가 있어야 고를 수 있다. */
	@Transactional
	public RoomView declare(long userId, long roundId, DeclareRequest request) {
		requireRequestId(request.requestId());
		if (request.declaration() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId와 declaration이 필요합니다.");
		}
		Declaration declaration = request.declaration();
		String hash = RequestHash.of(ACTION_DECLARE, "round=" + roundId, "declaration=" + declaration);
		Room room = lockRoomOf(roundId);
		GameSessionRepository.Round row = sessions.lockRound(roundId).orElseThrow(HiLoService::roundNotFound);
		lockUser(userId);
		var replayed = requests.replay(userId, request.requestId(), ACTION_DECLARE, hash, RoomView.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		Hand hand = requireInProgress(row);
		int seat = requireSeat(hand, userId);
		if (hand.round.phase() != HiLoRound.Phase.DECLARE || hand.round.folded(seat)) {
			throw ApiException.conflict("DECLARE_CLOSED", "지금은 선언할 수 없습니다.");
		}
		if (hand.round.hasDeclared(seat)) {
			throw ApiException.conflict("ALREADY_DECLARED", "이미 선언했습니다.");
		}
		if (declaration != Declaration.HIGH && hand.round.lowOf(seat) == null) {
			throw ApiException.conflict("NO_LOW_HAND", "숫자가 다른 카드 5장이 없어 로우·스윙을 선언할 수 없습니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_DECLARE, hash);
		hand.timedOut.remove(seat);
		hand.round.declare(seat, declaration);
		afterChange(room, hand, null);
		notifier.handChanged(room.id());
		RoomView response = view(request.requestId(), room, userId, hand);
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
		Hand hand = load(row);
		if (hand.round.phase() == HiLoRound.Phase.CHOICE) {
			for (int seat = 0; seat < hand.players.size(); seat++) {
				if (!hand.round.hasChosen(seat)) {
					hand.timedOut.add(seat);
				}
			}
			hand.round.timeoutChoice(hand.deck);
		}
		else if (hand.round.phase() == HiLoRound.Phase.DECLARE) {
			for (int seat = 0; seat < hand.players.size(); seat++) {
				if (!hand.round.folded(seat) && !hand.round.hasDeclared(seat)) {
					hand.timedOut.add(seat);
				}
			}
			hand.round.timeoutDeclare();
		}
		else {
			hand.timedOut.add(hand.round.actor());
			hand.round.timeout(hand.deck);
		}
		afterChange(room, hand, SevenPokerRules.BET_SECONDS);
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
	 * 진행 중인 판도 예약된 판도 없이 SevenPokerRules.IDLE_ROOM_MINUTES분 넘게 활동이 없는 방의 자리를 모두 비우고 닫는다(2026-11-11 점검 ③).
	 * 칩은 판 밖에서는 잔액에 그대로 있으므로 자리만 비우면 된다.
	 */
	@Transactional
	public void closeIdleRoom(long roomId) {
		Room room = poker.lockRoom(roomId).orElse(null);
		if (room == null || !poker.isIdle(roomId, SevenPokerRules.IDLE_ROOM_MINUTES)) {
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
	 * 자리 비움·나가기 예약·앤티보다 적은 잔액인 사람을 먼저 일으킨 뒤 남은 사람이 2명 이상이면 판을 연다.
	 * 각자 앤티를 내고(서버가 만든 SEVEN_POKER_ANTE 요청) 4장씩 받는다. 연 판을 돌려주고, 사람이 모자라면 null이다.
	 */
	private Hand startHand(Room room) {
		List<SeatRow> seats = new ArrayList<>(poker.seats(room.id()));
		for (SeatRow seat : List.copyOf(seats)) {
			if (seat.away() || seat.leaveAfterHand()) {
				room = removeSeat(room, seat, seats);
			}
		}
		Map<Long, Long> balances = lockUsers(seats.stream().map(SeatRow::userId).toList());
		for (SeatRow seat : List.copyOf(seats)) {
			if (balances.get(seat.userId()) < SevenPokerRules.ANTE) {
				room = removeSeat(room, seat, seats);
			}
		}
		if (seats.size() < SevenPokerRules.MIN_SEATS) {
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
		CardStack deck = new CardStack(decks.newDeck());
		HiLoRound round = HiLoRound.deal(stacks, deck);
		for (Player player : players) {
			long actionRequestId = requests.begin(player.userId(), UUID.randomUUID(), ACTION_ANTE,
					RequestHash.of(ACTION_ANTE, "round=" + roundId));
			long betId = poker.insertBet(roundId, player.sessionPlayerId(), SevenPokerRules.ANTE);
			long after = balances.get(player.userId()) - SevenPokerRules.ANTE;
			users.updateBalance(player.userId(), after);
			transactions.insert(player.userId(), actionRequestId, betId, ChipTransactionType.POT_DEBIT,
					-SevenPokerRules.ANTE, after);
			requests.complete(actionRequestId, Map.of("roundId", roundId));
		}
		Hand hand = new Hand(new GameSessionRepository.Round(roundId, room.id(), roundNo, "IN_PROGRESS", 0),
				new Stored(round.state(), deck.remaining(), players, Set.of()), null);
		hand.deadline = poker.insertRound(roundId, round.phase(), json(hand), SevenPokerRules.CHOICE_SECONDS);
		poker.scheduleNextHand(room.id(), null);
		notifier.roomChanged(room.id());
		return hand;
	}

	/**
	 * 엔진이 바뀐 뒤 공통 처리. 나가기를 예약한 사람의 차례면 바로 다이시키고, 판이 끝났으면 정산하며,
	 * 아니면 상태를 저장하고 판 버전을 올린다. resetSeconds가 null이면 마감 시각을 그대로 둔다.
	 */
	private void afterChange(Room room, Hand hand, Integer resetSeconds) {
		List<SeatRow> seats = poker.seats(room.id());
		Set<Long> leaving = new TreeSet<>();
		for (SeatRow seat : seats) {
			if (seat.leaveAfterHand()) {
				leaving.add(seat.sessionPlayerId());
			}
		}
		HiLoRound round = hand.round;
		while (round.phase() == HiLoRound.Phase.BETTING
				&& leaving.contains(hand.players.get(round.actor()).sessionPlayerId())) {
			round.act(round.actor(), SevenPokerAction.DIE, hand.deck);
		}
		// 나가기를 예약한 사람이 선언할 차례면 하이로 본다.
		if (round.phase() == HiLoRound.Phase.DECLARE) {
			for (int seat = 0; seat < hand.players.size() && round.phase() == HiLoRound.Phase.DECLARE; seat++) {
				if (!round.folded(seat) && !round.hasDeclared(seat)
						&& leaving.contains(hand.players.get(seat).sessionPlayerId())) {
					round.declare(seat, Declaration.HIGH);
				}
			}
		}
		if (round.phase() == HiLoRound.Phase.SETTLED) {
			settle(room, hand, seats);
			return;
		}
		// 베팅에서 선언으로 넘어가면(마감을 새로 잡는 요청에서만) 선언 제한 시간을 둔다.
		if (round.phase() == HiLoRound.Phase.DECLARE && resetSeconds != null) {
			resetSeconds = DECLARE_SECONDS;
		}
		hand.deadline = poker.updateRound(hand.row.id(), round.phase(), json(hand), resetSeconds);
		sessions.bumpVersion(hand.row.id());
		hand.bumped("IN_PROGRESS");
	}

	/**
	 * 받지 않은 베팅 반환(POT_RETURN)과 팟 지급(SETTLEMENT)을 사용자마다 서버가 만든 정산 요청에 기록한다.
	 * 지급 0은 거래를 만들지 않는다. 판이 끝나면 나가기 예약자는 일어나고, 시간 초과된 사람은 자리 비움이 된다.
	 */
	private void settle(Room room, Hand hand, List<SeatRow> seats) {
		long roundId = hand.row.id();
		HiLoRound round = hand.round;
		HiLoSettlement settlement = round.settlement();
		Map<Long, HiLoRepository.Bet> bets = poker.bets(roundId);
		Map<Long, Long> balances = lockUsers(hand.players.stream().map(Player::userId).toList());
		Set<Integer> winners = new TreeSet<>();
		for (HiLoSettlement.Pot pot : settlement.pots()) {
			pot.shares().forEach(share -> winners.add(share.seat()));
		}

		for (int seat = 0; seat < hand.players.size(); seat++) {
			Player player = hand.players.get(seat);
			HiLoRepository.Bet bet = bets.get(player.sessionPlayerId());
			long returned = settlement.returned().get(seat);
			long payout = settlement.payouts().get(seat);
			poker.settleBet(bet.id(), winners.contains(seat) ? "WIN" : "LOSE", payout);
			long balance = balances.get(player.userId());
			if (payout > 0) {
				long actionRequestId = requests.begin(player.userId(), UUID.randomUUID(), ACTION_SETTLE,
						RequestHash.of(ACTION_SETTLE, "round=" + roundId));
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
		List<HiLoSettlement.Pot> pots = settlement.pots();
		for (int i = 0; i < pots.size(); i++) {
			HiLoSettlement.Pot pot = pots.get(i);
			poker.insertPot(roundId, i + 1, pot.amount(), pot.fee());
			for (HiLoSettlement.Share share : pot.shares()) {
				poker.insertPotShare(roundId, i + 1, hand.players.get(share.seat()).sessionPlayerId(), share.side(),
						share.amount());
			}
		}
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
		poker.scheduleNextHand(room.id(), remaining.size() >= SevenPokerRules.MIN_SEATS ? NEXT_HAND_SECONDS : null);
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
			room = new Room(room.id(), room.name(), earliest.userId(), room.nextHandAt());
		}
		if (seats.size() < SevenPokerRules.MIN_SEATS) {
			poker.scheduleNextHand(room.id(), null);
		}
		return room;
	}

	private void debit(long userId, long actionRequestId, long betId, long amount, long balance) {
		long after = balance - amount;
		users.updateBalance(userId, after);
		poker.addStake(betId, amount);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.POT_DEBIT, -amount, after);
	}

	private void requireCanSit(long userId, long balance) {
		if (sessions.seatedAtPokerTable(userId)) {
			throw ApiException.conflict("ALREADY_SEATED", "이미 포커 방(세븐 포커·홀덤·하이로우)에 앉아 있습니다.");
		}
		if (sessions.hasUnsettledBet(userId)) {
			throw ApiException.conflict("GAME_IN_PROGRESS", "진행 중인 다른 게임을 먼저 끝내 주세요.");
		}
		if (balance < SevenPokerRules.MIN_BUY_IN) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "1,000칩 이상 있어야 앉을 수 있습니다.");
		}
	}

	private Room lockRoomOf(long roundId) {
		GameSessionRepository.Round found = sessions.findRound(roundId).orElseThrow(HiLoService::roundNotFound);
		return poker.lockRoom(found.sessionId()).orElseThrow(HiLoService::roundNotFound);
	}

	private Hand requireInProgress(GameSessionRepository.Round row) {
		if (!"IN_PROGRESS".equals(row.status())) {
			throw ApiException.conflict("ROUND_FINISHED", "이미 끝난 판입니다.");
		}
		return load(row);
	}

	private static int requireSeat(Hand hand, long userId) {
		int seat = hand.seatOf(userId);
		if (seat < 0) {
			throw ApiException.conflict("NOT_IN_HAND", "이 판에 참여하고 있지 않습니다.");
		}
		return seat;
	}

	private long lockUser(long userId) {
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

	// --- 화면 정보 ---

	/** hand는 이 요청에서 다룬 가장 최근 판이다. null이면 DB에서 가장 최근 판을 읽는다. */
	private RoomView view(UUID requestId, Room room, long viewerId, Hand hand) {
		return view(requestId, poker.findRoom(room.id()).orElse(room), poker.seats(room.id()), viewerId, hand);
	}

	/** current·seats는 방금 읽은 방과 지금 앉은 좌석이다. */
	private RoomView view(UUID requestId, Room current, List<SeatRow> seats, long viewerId, Hand hand) {
		List<SeatView> seatViews = seats.stream()
				.map(seat -> new SeatView(seat.seatNo(), seat.userId(), seat.nickname(),
						seat.userId() == current.hostUserId(), seat.away(), seat.leaveAfterHand(), seat.avatar(), seat.nameFrame(), seat.nameColor()))
				.toList();
		Integer mySeatNo = seats.stream()
				.filter(seat -> seat.userId() == viewerId)
				.map(SeatRow::seatNo)
				.findFirst()
				.orElse(null);
		Hand latest = hand != null ? hand
				: poker.latestRound(current.id())
						.map(found -> new Hand(
								new GameSessionRepository.Round(found.id(), current.id(), found.roundNo(), found.status(),
										found.version()),
								mapper.readValue(found.state().state(), Stored.class), found.state().deadline()))
						.orElse(null);
		long balance = users.findBalance(viewerId).orElseThrow(ChipService::userNotFound);
		return new RoomView(requestId, current.id(), current.name(), current.hostUserId(), mySeatNo, seatViews,
				current.nextHandAt(), latest == null ? null : handView(latest, viewerId), balance);
	}

	private HandView handView(Hand hand, long viewerId) {
		HiLoRound round = hand.round;
		HiLoSettlement settlement = round.settlement();
		int me = hand.seatOf(viewerId);
		List<PlayerView> players = new ArrayList<>();
		for (int seat = 0; seat < hand.players.size(); seat++) {
			Player player = hand.players.get(seat);
			List<Card> up = round.upCards(seat);
			List<Card> down = round.downCardsFor(me, seat);
			String handName = null;
			String lowName = null;
			if (down.size() == round.downCount(seat)) {
				List<Card> all = new ArrayList<>(up);
				all.addAll(down);
				handName = all.isEmpty() ? null : PokerHand.evaluate(all).category().label();
				lowName = LowHand.best(all).map(LowHand::label).orElse(null);
			}
			String openHandName = up.isEmpty() ? null : PokerHand.evaluate(up).category().label();
			boolean settled = round.phase() == HiLoRound.Phase.SETTLED;
			players.add(new PlayerView(player.seatNo(), player.userId(), round.stack(seat), round.streetBet(seat),
					round.contributed(seat), round.folded(seat), up, round.downCount(seat), down,
					round.phase() != HiLoRound.Phase.CHOICE || round.hasChosen(seat), handName, lowName, openHandName,
					round.hasDeclared(seat), seat == me || settled ? round.declaration(seat) : null,
					settlement == null ? null : settlement.payouts().get(seat)));
		}
		Map<SevenPokerAction, Long> myActions = new LinkedHashMap<>();
		if (me >= 0) {
			for (SevenPokerAction action : round.allowedActions(me)) {
				myActions.put(action, round.amountFor(me, action));
			}
		}
		List<PotView> pots = settlement == null ? List.of()
				: settlement.pots().stream()
						.map(pot -> new PotView(pot.amount(), pot.fee(), pot.shares().stream()
								.map(share -> new ShareView(hand.players.get(share.seat()).seatNo(), share.side(),
										share.amount()))
								.toList()))
						.toList();
		Integer actorSeatNo = round.actor() >= 0 ? hand.players.get(round.actor()).seatNo() : null;
		GameSessionRepository.Round row = hand.row;
		return new HandView(row.id(), row.roundNo(), row.version(), round.phase(), round.street(), actorSeatNo,
				hand.deadline, round.pot(), round.currentBet(), round.raises(), players,
				myActions, round.showdown(), pots);
	}

	// --- 저장 ---

	private Hand load(GameSessionRepository.Round row) {
		HiLoRepository.RoundState state = poker.roundState(row.id()).orElseThrow(HiLoService::roundNotFound);
		return new Hand(row, mapper.readValue(state.state(), Stored.class), state.deadline());
	}

	/** 끝난 판은 다시 카드를 받지 않으므로 남은 덱을 저장하지 않는다. */
	private String json(Hand hand) {
		List<Card> remaining = hand.round.phase() == HiLoRound.Phase.SETTLED ? List.of() : hand.deck.remaining();
		return mapper.writeValueAsString(new Stored(hand.round.state(), remaining, hand.players, hand.timedOut));
	}

	private String rulesSnapshot() {
		Map<String, Object> rules = new LinkedHashMap<>();
		rules.put("gameType", GAME_TYPE);
		rules.put("rulesVersion", RULES_VERSION);
		rules.put("decks", SevenPokerRules.DECKS);
		rules.put("seats", Map.of("min", SevenPokerRules.MIN_SEATS, "max", SevenPokerRules.MAX_SEATS));
		rules.put("ante", SevenPokerRules.ANTE);
		rules.put("bringIn", SevenPokerRules.BRING_IN);
		rules.put("unit", SevenPokerRules.UNIT);
		rules.put("maxRaises", SevenPokerRules.MAX_RAISES);
		rules.put("feePercent", SevenPokerRules.FEE_PERCENT);
		rules.put("minBuyIn", SevenPokerRules.MIN_BUY_IN);
		rules.put("seconds", Map.of("bet", SevenPokerRules.BET_SECONDS, "choice", SevenPokerRules.CHOICE_SECONDS,
				"declare", DECLARE_SECONDS));
		rules.put("lowHand", "DISTINCT_RANKS_ACE_LOW_NO_QUALIFIER");
		rules.put("swing", "MUST_WIN_BOTH");
		rules.put("hands", "KOREAN");
		return mapper.writeValueAsString(rules);
	}

	private static void requireRequestId(UUID requestId) {
		if (requestId == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
		}
	}

	private static ApiException roomNotFound() {
		return ApiException.notFound("ROOM_NOT_FOUND", "하이로우 방을 찾을 수 없습니다.");
	}

	private static ApiException roundNotFound() {
		return ApiException.notFound("ROUND_NOT_FOUND", "하이로우 판을 찾을 수 없습니다.");
	}
}
