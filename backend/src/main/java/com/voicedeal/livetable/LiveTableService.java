package com.voicedeal.livetable;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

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
import com.voicedeal.user.UserRepository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 바카라·드래곤 타이거 공유 테이블. 서버가 판을 계속 진행한다: 베팅 15초 → 마감 → 슈에서 배분·정산 → 결과 보여 주기 → 다음 판.
 * 판이 끝날 때 보는 사람(WebSocket 연결)이 없으면 쉬고, 누가 들어오면 다시 시작한다.
 *
 * 잠금 순서: 베팅·취소는 사용자 → 테이블(공유 잠금). 마감은 두 단계로 나눈다. ① 테이블을 배타 잠금해 CLOSING으로 바꿔 새 베팅을 막고,
 * ② 건 사람들을 id 순서로 잠근 뒤 테이블을 잠가 정산한다. ②는 사용자를 먼저 잠그므로 베팅 요청과 서로 기다리는 일이 없다.
 */
@Service
@Profile("!skeleton")
public class LiveTableService {

	static final String ACTION_BET = "LIVE_TABLE_BET";
	static final String ACTION_CANCEL = "LIVE_TABLE_CANCEL";
	static final String ACTION_SETTLE = "LIVE_TABLE_SETTLE";
	/** 베팅 시간(2026-11-03 사용자 결정). */
	public static final int BETTING_SECONDS = 15;
	/** 남은 카드가 슈의 1/5보다 적으면 판 사이에 새로 섞는다. */
	static final int RESHUFFLE_DIVISOR = 5;
	private static final TypeReference<List<Card>> CARDS = new TypeReference<>() {
	};

	public record BetRequest(String spot, Long stake) {
	}

	public record PlaceRequest(UUID requestId, Long roundId, List<BetRequest> bets) {
	}

	public record CancelRequest(UUID requestId, Long roundId) {
	}

	public record PlaceResponse(UUID requestId, long roundId, List<BetRequest> bets, long balanceAfter) {
	}

	public record SpotTotal(String spot, long amount, int players) {
	}

	/** 내 베팅. outcome·payout은 정산 뒤에만 있다(지면 payout 0, 타이 절반 반환은 LOSE와 절반). */
	public record MyBet(String spot, long stake, String outcome, Long payout) {
	}

	/**
	 * 테이블 상태. phaseEndsAt은 베팅 마감(BETTING)이나 다음 판 시각(SHOWING), settledAt은 결과가 나온 시각이다.
	 * 화면은 serverNow와 제 시계의 차이로 남은 시간과 카드 공개 진행을 맞춘다. 결과(result)는 정산된 판에만 있다.
	 * road는 이 슈의 승자 기록이며 결과를 보여 주는 중(SHOWING)에는 이번 판을 빼고 준다.
	 */
	public record TableView(String game, String phase, Long roundId, Integer roundNo, OffsetDateTime phaseEndsAt,
			OffsetDateTime settledAt, OffsetDateTime serverNow, int bettingSeconds, int shoeNo, boolean newShoe,
			int cardsLeft, int watchers, List<SpotTotal> totals, List<MyBet> myBets, Object result, long balance,
			List<String> road) {
	}

	private final Map<String, LiveTableRules<?>> rules = new LinkedHashMap<>();
	private final LiveTableRepository tables;
	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final ChipTransactionRepository transactions;
	private final LiveTableNotifier notifier;
	private final LiveShoeFactory shoes;
	private final ObjectMapper mapper;
	private final SharedViews views;

	public LiveTableService(List<LiveTableRules<?>> rules, LiveTableRepository tables, UserRepository users,
			IdempotentRequests requests, GameSessionRepository sessions, ChipTransactionRepository transactions,
			LiveTableNotifier notifier, LiveShoeFactory shoes, ObjectMapper mapper, SharedViews views) {
		rules.forEach(r -> this.rules.put(r.gameType(), r));
		this.tables = tables;
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.transactions = transactions;
		this.notifier = notifier;
		this.shoes = shoes;
		this.mapper = mapper;
		this.views = views;
	}

	public List<String> games() {
		return List.copyOf(rules.keySet());
	}

	private LiveTableRules<?> rules(String gameType) {
		LiveTableRules<?> found = rules.get(gameType);
		if (found == null) {
			throw ApiException.notFound("TABLE_NOT_FOUND", "테이블을 찾을 수 없습니다.");
		}
		return found;
	}

	@Transactional(readOnly = true)
	public TableView view(String gameType, long userId) {
		return view(rules(gameType), userId);
	}

	/** 모든 사람에게 같은 부분. 판·단계·슈가 같고 그 뒤로 커밋된 변화가 없으면 다시 읽지 않는다({@link SharedViews}). */
	private record Shared(int shoeSize, LiveTableRepository.RoundInfo info, Object result, List<SpotTotal> totals,
			List<String> road) {
	}

	/** 사람마다 다른 부분(잔액·내 베팅)만 그때 읽는다. 테이블 상태·DB 시각·잔액은 쿼리 한 번이다. */
	private <R> TableView view(LiveTableRules<R> game, long userId) {
		LiveTableRepository.ViewState state = tables.viewState(game.gameType(), userId).orElseThrow();
		if (state.balance() == null) {
			throw ChipService.userNotFound();
		}
		LiveTableRepository.Table table = state.table();
		long balance = state.balance();
		OffsetDateTime now = table.serverNow();
		Shared shared = views.get(game.gameType(),
				List.of(table.sessionId(), String.valueOf(table.roundId()), table.phase(), table.shoeNo()),
				() -> shared(game, table));
		int cardsLeft = Math.max(0, shared.shoeSize() - table.shoePos());
		int watchers = notifier.watchers(game.gameType());
		if (table.roundId() == null) {
			return new TableView(game.gameType(), table.phase(), null, null, table.phaseEndsAt(), null, now,
					BETTING_SECONDS, table.shoeNo(), false, cardsLeft, watchers, List.of(), List.of(), null, balance,
					List.of());
		}
		long roundId = table.roundId();
		LiveTableRepository.RoundInfo info = shared.info();
		List<MyBet> mine = tables.betsOf(roundId, table.sessionId(), userId).stream()
				.map(b -> new MyBet(game.spotOf(b.target()), b.stake(), b.outcome(), b.payout())).toList();
		return new TableView(game.gameType(), table.phase(), roundId, info.roundNo(), table.phaseEndsAt(),
				info.settledAt(), now, BETTING_SECONDS, info.shoeNo(), info.firstOfShoe(), cardsLeft, watchers,
				shared.totals(), mine, shared.result(), balance, shared.road());
	}

	private <R> Shared shared(LiveTableRules<R> game, LiveTableRepository.Table table) {
		int shoeSize = tables.shoeSize(game.gameType());
		if (table.roundId() == null) {
			return new Shared(shoeSize, null, null, List.of(), List.of());
		}
		long roundId = table.roundId();
		LiveTableRepository.RoundInfo info = tables.roundInfo(roundId).orElseThrow();
		R result = game.load(roundId).orElse(null);
		List<SpotTotal> totals = tables.totals(roundId).stream()
				.map(t -> new SpotTotal(game.spotOf(t.target()), t.amount(), t.players())).toList();
		List<String> road = new ArrayList<>(game.road(table.sessionId(), info.shoeNo()));
		if ("SHOWING".equals(table.phase()) && result != null && !road.isEmpty()) {
			road.removeLast();
		}
		return new Shared(shoeSize, info, result, totals, List.copyOf(road));
	}

	/** 이번 판에 건다. 한 판에 한 번 걸고, 바꾸려면 취소 후 다시 건다. 건 칩은 바로 잔액에서 빠진다. */
	@Transactional
	public PlaceResponse place(String gameType, long userId, PlaceRequest request) {
		LiveTableRules<?> game = rules(gameType);
		if (request.requestId() == null || request.roundId() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, roundId, bets가 필요합니다.");
		}
		List<LiveTableRules.Stake> stakes = game.validate(request.bets());
		long total = stakes.stream().mapToLong(LiveTableRules.Stake::stake).sum();
		String hash = RequestHash.of(ACTION_BET, "game=" + gameType, "roundId=" + request.roundId(),
				"bets=" + stakes.stream().map(s -> s.target() + ":" + s.stake()).collect(Collectors.joining(",")));

		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_BET, hash, PlaceResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		sessions.requireNotSeatedInSevenPoker(userId);
		LiveTableRepository.Table table = tables.lockShared(gameType);
		requireOpen(table, request.roundId());
		long seat = tables.seat(table.sessionId(), userId).orElseGet(() -> tables.addSeat(table.sessionId(), userId));
		if (!tables.bets(request.roundId(), seat).isEmpty()) {
			throw ApiException.conflict("ALREADY_BET", "이번 판에 이미 걸었어요. 바꾸려면 취소하고 다시 걸어 주세요.");
		}
		if (balance < total) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}

		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_BET, hash);
		for (LiveTableRules.Stake stake : stakes) {
			long betId = tables.insertBet(request.roundId(), seat, stake.target(), stake.stake());
			balance -= stake.stake();
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -stake.stake(), balance);
		}
		PlaceResponse response = new PlaceResponse(request.requestId(), request.roundId(),
				stakes.stream().map(s -> new BetRequest(game.spotOf(s.target()), s.stake())).toList(), balance);
		requests.complete(actionRequestId, response);
		notifier.tableChanged(gameType);
		return response;
	}

	/** 마감 전에 이번 판 내 베팅을 모두 물린다. */
	@Transactional
	public PlaceResponse cancel(String gameType, long userId, CancelRequest request) {
		LiveTableRules<?> game = rules(gameType);
		if (request.requestId() == null || request.roundId() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, roundId가 필요합니다.");
		}
		String hash = RequestHash.of(ACTION_CANCEL, "game=" + gameType, "roundId=" + request.roundId());
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_CANCEL, hash, PlaceResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		LiveTableRepository.Table table = tables.lockShared(gameType);
		requireOpen(table, request.roundId());
		List<LiveTableRepository.Bet> mine = tables.seat(table.sessionId(), userId)
				.map(seat -> tables.bets(request.roundId(), seat)).orElse(List.of());
		if (mine.isEmpty()) {
			throw ApiException.conflict("NO_BET", "이번 판에 건 칩이 없어요.");
		}
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_CANCEL, hash);
		for (LiveTableRepository.Bet bet : mine) {
			tables.refundBet(bet.id());
			balance += bet.stake();
			users.updateBalance(userId, balance);
			transactions.insert(userId, actionRequestId, bet.id(), ChipTransactionType.REFUND, bet.stake(), balance);
		}
		PlaceResponse response = new PlaceResponse(request.requestId(), request.roundId(),
				mine.stream().map(b -> new BetRequest(game.spotOf(b.target()), b.stake())).toList(), balance);
		requests.complete(actionRequestId, response);
		notifier.tableChanged(gameType);
		return response;
	}

	private static void requireOpen(LiveTableRepository.Table table, long roundId) {
		if (table.roundId() == null || table.roundId() != roundId) {
			throw ApiException.conflict("STALE_ROUND", "판이 바뀌었어요. 지금 판에 다시 걸어 주세요.");
		}
		if (!table.open()) {
			throw ApiException.conflict("BETTING_CLOSED", "베팅 시간이 끝났어요. 다음 판에 걸어 주세요.");
		}
	}

	/** ① 마감 시각이 지난 베팅을 닫는다(진행 중인 베팅 요청이 끝날 때까지 기다림). 닫았으면 true. */
	@Transactional
	public boolean close(String gameType) {
		LiveTableRepository.Table table = tables.lock(gameType);
		if (!"BETTING".equals(table.phase()) || !table.due()) {
			return false;
		}
		tables.setPhase(gameType, "CLOSING", table.roundId(), null);
		return true;
	}

	/** ② 닫힌 판을 배분·정산하고 결과를 보여 주는 단계로 넘긴다. */
	@Transactional
	public void settle(String gameType) {
		settle(rules(gameType));
	}

	private <R> void settle(LiveTableRules<R> game) {
		String gameType = game.gameType();
		LiveTableRepository.Table peek = tables.find(gameType).orElseThrow();
		if (!"CLOSING".equals(peek.phase())) {
			return;
		}
		Map<Long, Long> balances = new HashMap<>();
		for (long userId : tables.bettorIds(peek.roundId())) {
			balances.put(userId, users.lockBalance(userId).orElseThrow(ChipService::userNotFound));
		}
		LiveTableRepository.Table table = tables.lock(gameType);
		if (!"CLOSING".equals(table.phase())) {
			return;
		}
		long roundId = table.roundId();
		List<Card> shoe = mapper.readValue(tables.shoe(gameType), CARDS);
		CardStack cards = new CardStack(shoe.subList(table.shoePos(), shoe.size()));
		R result = game.deal(cards);
		game.store(roundId, result);
		tables.setShoePos(gameType, shoe.size() - cards.remaining().size());

		Map<Long, List<LiveTableRepository.Bet>> byUser = new LinkedHashMap<>();
		for (LiveTableRepository.Bet bet : tables.bets(roundId, null)) {
			byUser.computeIfAbsent(bet.userId(), id -> new ArrayList<>()).add(bet);
		}
		for (var entry : byUser.entrySet()) {
			long userId = entry.getKey();
			long balance = balances.containsKey(userId) ? balances.get(userId)
					: users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
			long actionRequestId = requests.begin(userId, UUID.randomUUID(), ACTION_SETTLE,
					RequestHash.of(ACTION_SETTLE, "game=" + gameType, "roundId=" + roundId));
			long paid = 0;
			for (LiveTableRepository.Bet bet : entry.getValue()) {
				LiveTableRules.Payout payout = game.payout(bet.target(), bet.stake(), result);
				tables.settleBet(bet.id(), payout.outcome(), payout.amount());
				if (payout.amount() > 0) {
					balance += payout.amount();
					paid += payout.amount();
					users.updateBalance(userId, balance);
					transactions.insert(userId, actionRequestId, bet.id(), ChipTransactionType.SETTLEMENT,
							payout.amount(), balance);
				}
			}
			requests.complete(actionRequestId, Map.of("roundId", roundId, "payout", paid));
		}
		sessions.settleRound(roundId);
		tables.setPhase(gameType, "SHOWING", roundId, game.showMillis(result) / 1000.0);
		notifier.phaseChanged(gameType);
	}

	/**
	 * 쉬는 테이블이나 결과 보여 주기가 끝난 테이블에서 다음 판을 연다. 보는 사람이 없으면 쉰다(IDLE).
	 * 슈가 비었거나 1/5보다 적게 남았으면 먼저 새로 섞는다.
	 */
	@Transactional
	public void advance(String gameType, int watchers) {
		LiveTableRules<?> game = rules(gameType);
		LiveTableRepository.Table table = tables.lock(gameType);
		boolean showingDone = "SHOWING".equals(table.phase()) && table.due();
		if (!showingDone && !"IDLE".equals(table.phase())) {
			return;
		}
		if (watchers <= 0) {
			if (showingDone) {
				tables.setPhase(gameType, "IDLE", table.roundId(), null);
				notifier.phaseChanged(gameType);
			}
			return;
		}
		int size = tables.shoeSize(gameType);
		int shoeNo = table.shoeNo();
		if (size == 0 || size - table.shoePos() < size / RESHUFFLE_DIVISOR) {
			tables.newShoe(gameType, mapper.writeValueAsString(shoes.newShoe(game.decks())));
			shoeNo++;
		}
		int roundNo = sessions.lastRoundNo(table.sessionId()) + 1;
		long roundId = sessions.createRound(table.sessionId(), roundNo, game.rulesSnapshot());
		tables.insertRound(roundId, gameType, shoeNo, BETTING_SECONDS);
		tables.setPhase(gameType, "BETTING", roundId, (double) BETTING_SECONDS);
		notifier.phaseChanged(gameType);
	}
}
