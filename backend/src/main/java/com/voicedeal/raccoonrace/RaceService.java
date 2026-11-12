package com.voicedeal.raccoonrace;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.chip.ChipService;
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.livetable.LiveTableNotifier;
import com.voicedeal.livetable.LiveTableRepository;
import com.voicedeal.livetable.SharedViews;
import com.voicedeal.user.UserRepository;

/**
 * 너구리 경주 공유 테이블. 서버가 판을 계속 진행한다: 베팅 15초 → 경주(약 7~9초) → 결과 4초 → 다음 판(보는 사람이 없으면 쉼).
 * 한 사람 한 판에 너구리 한 마리에만 걸고, 1등을 맞히면 2.9배(원금 포함)를 받는다(2026-11-03 사용자 결정).
 *
 * 잠금 순서는 크래시와 같다: 베팅·취소는 사용자 → 테이블(공유 잠금). 정산은 건 사람들을 id 순서로 먼저 잠근 뒤
 * 테이블을 배타 잠금한다. 같은 베팅은 ACCEPTED일 때만 정산하므로 두 번 지급하지 않는다.
 */
@Service
@Profile("!skeleton")
public class RaceService {

	public static final String GAME = "RACCOON_RACE";
	static final String ACTION_BET = "RACE_BET";
	static final String ACTION_CANCEL = "RACE_CANCEL";
	static final String ACTION_SETTLE = "RACE_SETTLE";
	public static final int BETTING_SECONDS = 15;
	/** 경주가 끝난 뒤 결과를 보여 주는 시간. */
	public static final int SHOW_SECONDS = 4;
	static final int HISTORY = 20;
	static final int PLAYER_LIMIT = 30;
	static final long MIN_STAKE = 100;

	public record PlaceRequest(UUID requestId, Long roundId, Integer lane, Long stake) {
	}

	public record RoundRequest(UUID requestId, Long roundId) {
	}

	public record PlaceResponse(UUID requestId, long roundId, int lane, long stake, long balanceAfter) {
	}

	/** 내 베팅. payout·outcome은 정산된 뒤에만 있다. */
	public record MyBet(int lane, long stake, String outcome, Long payout) {
	}

	/** 이번 판 건 사람. */
	public record PlayerBet(String nickname, int lane, long stake, String outcome, boolean me) {
	}

	/**
	 * 테이블 상태. splits는 출발한 뒤에만(RUNNING부터) 있고 화면이 startedAt·serverNow로 너구리 자리를 그린다.
	 * winner는 결과를 보여 줄 때(SHOWING·IDLE)만 있다. phaseEndsAt은 베팅 마감·경주 끝·다음 판 시각이다.
	 * laneTotals는 너구리마다 이번 판에 걸린 칩 합, history는 최근 1등(새것부터, 결과를 보여 주는 중이면 이번 판 포함)이다.
	 */
	public record TableView(String phase, Long roundId, Integer roundNo, OffsetDateTime phaseEndsAt, OffsetDateTime startedAt,
			OffsetDateTime serverNow, int bettingSeconds, double payout, List<List<Integer>> splits, Integer winner,
			int watchers, long balance, MyBet myBet, List<PlayerBet> players, int playerCount, List<Long> laneTotals,
			List<Integer> history) {
	}

	private final RaceRepository race;
	private final LiveTableRepository tables;
	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final ChipTransactionRepository transactions;
	private final LiveTableNotifier notifier;
	private final SharedViews views;
	private final SecureRandom random = new SecureRandom();

	public RaceService(RaceRepository race, LiveTableRepository tables, UserRepository users, IdempotentRequests requests,
			GameSessionRepository sessions, ChipTransactionRepository transactions, LiveTableNotifier notifier,
			SharedViews views) {
		this.race = race;
		this.tables = tables;
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.transactions = transactions;
		this.notifier = notifier;
		this.views = views;
	}

	/** 모든 사람에게 같은 부분. 판·단계가 같고 그 뒤로 커밋된 변화가 없으면 다시 읽지 않는다({@link SharedViews}). */
	private record Shared(Integer roundNo, RaceRepository.Page players, List<Long> laneTotals, List<Integer> history) {
	}

	/** 테이블 상태·DB 시각·잔액 한 번, 내 베팅 한 번. 나머지(기록·참가자·너구리별 합)는 {@link SharedViews}에서. */
	@Transactional(readOnly = true)
	public TableView view(long userId) {
		RaceRepository.ViewState state = race.viewState(userId);
		if (state.balance() == null) {
			throw ChipService.userNotFound();
		}
		RaceRepository.Table table = state.table();
		long balance = state.balance();
		OffsetDateTime now = table.serverNow();
		int watchers = notifier.watchers(GAME);
		Shared shared = views.get(GAME, List.of(table.sessionId(), String.valueOf(table.roundId()), table.phase()), () -> {
			List<Integer> history = race.history(table.sessionId(), HISTORY);
			if (table.roundId() == null) {
				return new Shared(null, new RaceRepository.Page(List.of(), 0), List.of(0L, 0L, 0L), history);
			}
			long[] totals = new long[RaceRules.LANES];
			tables.totals(table.roundId()).forEach(t -> totals[RaceRules.lane(t.target()) - 1] += t.amount());
			return new Shared(race.roundNo(table.roundId()).orElse(null), race.topBets(table.roundId(), PLAYER_LIMIT),
					List.of(totals[0], totals[1], totals[2]), history);
		});
		if (table.roundId() == null) {
			return new TableView(table.phase(), null, null, table.phaseEndsAt(), null, now, BETTING_SECONDS, 2.9, null, null,
					watchers, balance, null, List.of(), 0, shared.laneTotals(), shared.history());
		}
		long roundId = table.roundId();
		boolean started = !"BETTING".equals(table.phase());
		boolean shown = "SHOWING".equals(table.phase()) || "IDLE".equals(table.phase());
		MyBet mine = race.bets(roundId, userId).stream().findFirst()
				.map(b -> new MyBet(b.lane(), b.stake(), b.outcome(), b.payout())).orElse(null);
		List<PlayerBet> players = shared.players().bets().stream()
				.map(b -> new PlayerBet(b.nickname(), b.lane(), b.stake(), b.outcome(), b.userId() == userId)).toList();
		return new TableView(table.phase(), roundId, shared.roundNo(), table.phaseEndsAt(),
				table.startedAt(), now, BETTING_SECONDS, 2.9, started ? table.race().splits() : null,
				shown ? table.race().winner() : null, watchers, balance, mine, players, shared.players().count(),
				shared.laneTotals(), shared.history());
	}

	/** 이번 판에 너구리 한 마리를 골라 건다. 한 판에 한 번, 건 칩은 바로 잔액에서 빠진다. */
	@Transactional
	public PlaceResponse place(long userId, PlaceRequest request) {
		if (request.requestId() == null || request.roundId() == null || request.lane() == null || request.stake() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, roundId, lane, stake가 필요합니다.");
		}
		int lane = request.lane();
		if (lane < 1 || lane > RaceRules.LANES) {
			throw ApiException.badRequest("INVALID_LANE", "1~3번 너구리 중에 골라 주세요.");
		}
		long stake = request.stake();
		if (stake < MIN_STAKE || stake % MIN_STAKE != 0) {
			throw ApiException.badRequest("INVALID_BET", "100칩 이상, 100칩 단위로 걸어 주세요.");
		}
		String hash = RequestHash.of(ACTION_BET, "roundId=" + request.roundId(), "lane=" + lane, "stake=" + stake);

		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_BET, hash, PlaceResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		sessions.requireNotSeatedInSevenPoker(userId);
		RaceRepository.Table table = race.lockShared();
		requireRound(table, request.roundId());
		if (!table.open()) {
			throw ApiException.conflict("BETTING_CLOSED", "베팅 시간이 끝났어요. 다음 판에 걸어 주세요.");
		}
		long seat = tables.seat(table.sessionId(), userId).orElseGet(() -> tables.addSeat(table.sessionId(), userId));
		if (!race.bets(request.roundId(), userId).isEmpty()) {
			throw ApiException.conflict("ALREADY_BET", "이번 판에 이미 걸었어요. 바꾸려면 취소하고 다시 걸어 주세요.");
		}
		if (balance < stake) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_BET, hash);
		long betId = tables.insertBet(request.roundId(), seat, RaceRules.target(lane), stake);
		balance -= stake;
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -stake, balance);
		PlaceResponse response = new PlaceResponse(request.requestId(), request.roundId(), lane, stake, balance);
		requests.complete(actionRequestId, response);
		notifier.tableChanged(GAME);
		return response;
	}

	/** 베팅 마감 전에 이번 판 베팅을 물린다. */
	@Transactional
	public PlaceResponse cancel(long userId, RoundRequest request) {
		if (request.requestId() == null || request.roundId() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, roundId가 필요합니다.");
		}
		String hash = RequestHash.of(ACTION_CANCEL, "roundId=" + request.roundId());
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_CANCEL, hash, PlaceResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		RaceRepository.Table table = race.lockShared();
		requireRound(table, request.roundId());
		if (!table.open()) {
			throw ApiException.conflict("BETTING_CLOSED", "베팅 시간이 끝나 취소할 수 없어요.");
		}
		RaceRepository.Bet bet = race.bets(request.roundId(), userId).stream().findFirst()
				.orElseThrow(() -> ApiException.conflict("NO_BET", "이번 판에 건 칩이 없어요."));
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_CANCEL, hash);
		tables.refundBet(bet.id());
		balance += bet.stake();
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, bet.id(), ChipTransactionType.REFUND, bet.stake(), balance);
		PlaceResponse response = new PlaceResponse(request.requestId(), request.roundId(), bet.lane(), bet.stake(), balance);
		requests.complete(actionRequestId, response);
		notifier.tableChanged(GAME);
		return response;
	}

	private static void requireRound(RaceRepository.Table table, long roundId) {
		if (table.roundId() == null || table.roundId() != roundId) {
			throw ApiException.conflict("STALE_ROUND", "판이 바뀌었어요. 지금 판을 다시 확인해 주세요.");
		}
	}

	/** 베팅 마감 시각이 지났으면 출발한다(진행 중인 베팅 요청이 끝날 때까지 기다림). 출발했으면 true. */
	@Transactional
	public boolean start() {
		RaceRepository.Table table = race.lock();
		if (!"BETTING".equals(table.phase()) || !table.due()) {
			return false;
		}
		race.markStarted(table.roundId());
		race.setPhase("RUNNING", table.roundId(), table.race().durationMs() / 1000.0);
		notifier.phaseChanged(GAME);
		return true;
	}

	/** 경주가 끝난 판을 정산한다. 1등에 건 사람은 2.9배를 받고 나머지는 진다. */
	@Transactional
	public void finish() {
		RaceRepository.Table peek = race.find();
		if (!"RUNNING".equals(peek.phase()) || !peek.due()) {
			return;
		}
		Map<Long, Long> balances = new HashMap<>();
		for (long id : tables.bettorIds(peek.roundId())) {
			balances.put(id, users.lockBalance(id).orElseThrow(ChipService::userNotFound));
		}
		RaceRepository.Table table = race.lock();
		if (!"RUNNING".equals(table.phase()) || !table.due() || !peek.roundId().equals(table.roundId())) {
			return;
		}
		long roundId = table.roundId();
		int winner = table.race().winner();
		for (RaceRepository.Bet bet : race.bets(roundId, null)) {
			if ("ACCEPTED".equals(bet.status()) && bet.lane() == winner) {
				pay(bet, roundId, balances);
			}
		}
		race.loseRest(roundId);
		race.markFinished(roundId);
		sessions.settleRound(roundId);
		race.setPhase("SHOWING", roundId, (double) SHOW_SECONDS);
		notifier.phaseChanged(GAME);
	}

	private void pay(RaceRepository.Bet bet, long roundId, Map<Long, Long> balances) {
		long payout = RaceRules.payout(bet.stake());
		if (!race.settle(bet.id(), "WIN", payout)) {
			return;
		}
		long userId = bet.userId();
		long balance = balances.get(userId) + payout;
		balances.put(userId, balance);
		long actionRequestId = requests.begin(userId, UUID.randomUUID(), ACTION_SETTLE,
				RequestHash.of(ACTION_SETTLE, "roundId=" + roundId, "betId=" + bet.id()));
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, bet.id(), ChipTransactionType.SETTLEMENT, payout, balance);
		requests.complete(actionRequestId, Map.of("roundId", roundId, "lane", bet.lane(), "payout", payout));
	}

	/** 쉬는 테이블이나 결과 보여 주기가 끝난 테이블에서 다음 판을 연다. 보는 사람이 없으면 쉰다(IDLE). */
	@Transactional
	public void advance(int watchers) {
		RaceRepository.Table table = race.lock();
		boolean showingDone = "SHOWING".equals(table.phase()) && table.due();
		if (!showingDone && !"IDLE".equals(table.phase())) {
			return;
		}
		if (watchers <= 0) {
			if (showingDone) {
				race.setPhase("IDLE", table.roundId(), null);
				notifier.phaseChanged(GAME);
			}
			return;
		}
		int roundNo = sessions.lastRoundNo(table.sessionId()) + 1;
		long roundId = sessions.createRound(table.sessionId(), roundNo, RaceRules.rulesSnapshot());
		race.insertRound(roundId, RaceRules.draw(random));
		race.setPhase("BETTING", roundId, (double) BETTING_SECONDS);
		notifier.phaseChanged(GAME);
	}
}
