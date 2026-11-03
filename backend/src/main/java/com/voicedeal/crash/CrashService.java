package com.voicedeal.crash;

import java.math.BigDecimal;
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
import com.voicedeal.user.UserRepository;

/**
 * 크래시 공유 테이블. 서버가 판을 계속 진행한다: 베팅 10초 → 배수 상승 → 터짐 → 결과 4초 → 다음 판(보는 사람이 없으면 쉼).
 * 배수가 오르는 동안 "멈추기"를 누르면 그 순간(DB 시각) 배수로 바로 받고, 자동 멈춤 배수에 닿으면 서버가 대신 멈춘다.
 *
 * 잠금 순서는 공유 테이블과 같다: 베팅·취소·멈추기는 사용자 → 테이블(공유 잠금). 자동 멈춤·터짐은 관련된 사람들을 id 순서로
 * 먼저 잠근 뒤 테이블을 배타 잠금한다. 같은 베팅은 사용자 잠금 아래에서 ACCEPTED일 때만 정산하므로 두 번 지급하지 않는다.
 */
@Service
@Profile("!skeleton")
public class CrashService {

	public static final String GAME = "CRASH";
	static final String ACTION_BET = "CRASH_BET";
	static final String ACTION_CANCEL = "CRASH_CANCEL";
	static final String ACTION_CASHOUT = "CRASH_CASHOUT";
	static final String ACTION_SETTLE = "CRASH_SETTLE";
	public static final int BETTING_SECONDS = 10;
	/** 터진 뒤 결과를 보여 주는 시간. */
	public static final int SHOW_SECONDS = 4;
	static final int HISTORY = 20;
	static final int PLAYER_LIMIT = 30;
	static final long MIN_STAKE = 100;

	public record PlaceRequest(UUID requestId, Long roundId, Long stake, BigDecimal autoCashout) {
	}

	public record RoundRequest(UUID requestId, Long roundId) {
	}

	public record PlaceResponse(UUID requestId, long roundId, long stake, BigDecimal autoCashout, long balanceAfter) {
	}

	public record CashoutResponse(UUID requestId, long roundId, BigDecimal multiplier, long payout, long balanceAfter) {
	}

	/** 내 베팅. cashout·payout·outcome은 멈췄거나 정산된 뒤에만 있다. */
	public record MyBet(long stake, BigDecimal autoCashout, BigDecimal cashout, String outcome, Long payout) {
	}

	/** 이번 판 건 사람. 다른 사람의 자동 멈춤 배수는 내보내지 않는다. */
	public record PlayerBet(String nickname, long stake, BigDecimal cashout, String outcome, boolean me) {
	}

	/**
	 * 테이블 상태. 배수는 화면이 startedAt·serverNow·growth로 직접 그린다(배수 = e^(growth·지난 초)).
	 * crashPoint는 터진 뒤(SHOWING)에만 있다. phaseEndsAt은 베팅 마감(BETTING)이나 다음 판 시각(SHOWING)이다.
	 * history는 최근 터진 배수(새것부터, 결과를 보여 주는 중이면 이번 판 포함)다.
	 */
	public record TableView(String phase, Long roundId, Integer roundNo, OffsetDateTime phaseEndsAt,
			OffsetDateTime startedAt, OffsetDateTime serverNow, int bettingSeconds, double growth, BigDecimal maxMultiplier,
			BigDecimal crashPoint, int watchers, long balance, MyBet myBet, List<PlayerBet> players, int playerCount,
			List<BigDecimal> history) {
	}

	private final CrashRepository crash;
	private final LiveTableRepository tables;
	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final ChipTransactionRepository transactions;
	private final LiveTableNotifier notifier;
	private final SecureRandom random = new SecureRandom();

	public CrashService(CrashRepository crash, LiveTableRepository tables, UserRepository users, IdempotentRequests requests,
			GameSessionRepository sessions, ChipTransactionRepository transactions, LiveTableNotifier notifier) {
		this.crash = crash;
		this.tables = tables;
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.transactions = transactions;
		this.notifier = notifier;
	}

	@Transactional(readOnly = true)
	public TableView view(long userId) {
		CrashRepository.Table table = crash.find();
		long balance = users.findBalance(userId).orElseThrow(ChipService::userNotFound);
		OffsetDateTime now = tables.now();
		int watchers = notifier.watchers(GAME);
		List<BigDecimal> history = crash.history(table.sessionId(), HISTORY);
		if (table.roundId() == null) {
			return new TableView(table.phase(), null, null, table.phaseEndsAt(), null, now, BETTING_SECONDS,
					CrashRules.GROWTH, CrashRules.MAX, null, watchers, balance, null, List.of(), 0, history);
		}
		long roundId = table.roundId();
		boolean shown = "SHOWING".equals(table.phase()) || "IDLE".equals(table.phase());
		List<CrashRepository.Bet> all = crash.bets(roundId, null);
		MyBet mine = all.stream().filter(b -> b.userId() == userId).findFirst()
				.map(b -> new MyBet(b.stake(), b.autoCashout(), b.cashout(), b.outcome(), b.payout())).orElse(null);
		List<PlayerBet> players = all.stream().limit(PLAYER_LIMIT)
				.map(b -> new PlayerBet(b.nickname(), b.stake(), b.cashout(), b.outcome(), b.userId() == userId)).toList();
		return new TableView(table.phase(), roundId, crash.roundNo(roundId).orElse(null), table.phaseEndsAt(),
				table.startedAt(), now, BETTING_SECONDS, CrashRules.GROWTH, CrashRules.MAX,
				shown ? table.crashPoint() : null, watchers, balance, mine, players, all.size(), history);
	}

	/** 이번 판에 건다. 한 판에 한 번, 건 칩은 바로 잔액에서 빠진다. 자동 멈춤 배수는 고르지 않아도 된다. */
	@Transactional
	public PlaceResponse place(long userId, PlaceRequest request) {
		if (request.requestId() == null || request.roundId() == null || request.stake() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, roundId, stake가 필요합니다.");
		}
		long stake = request.stake();
		if (stake < MIN_STAKE || stake % MIN_STAKE != 0) {
			throw ApiException.badRequest("INVALID_BET", "100칩 이상, 100칩 단위로 걸어 주세요.");
		}
		if (!CrashRules.validAuto(request.autoCashout())) {
			throw ApiException.badRequest("INVALID_AUTO_CASHOUT", "자동 멈춤은 1.01~100배 사이로 정해 주세요.");
		}
		BigDecimal auto = request.autoCashout() == null ? null : request.autoCashout().setScale(2);
		String hash = RequestHash.of(ACTION_BET, "roundId=" + request.roundId(), "stake=" + stake,
				"auto=" + (auto == null ? "" : auto.toPlainString()));

		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_BET, hash, PlaceResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		sessions.requireNotSeatedInSevenPoker(userId);
		CrashRepository.Table table = crash.lockShared();
		requireRound(table, request.roundId());
		if (!table.open()) {
			throw ApiException.conflict("BETTING_CLOSED", "베팅 시간이 끝났어요. 다음 판에 걸어 주세요.");
		}
		long seat = tables.seat(table.sessionId(), userId).orElseGet(() -> tables.addSeat(table.sessionId(), userId));
		if (!crash.bets(request.roundId(), userId).isEmpty()) {
			throw ApiException.conflict("ALREADY_BET", "이번 판에 이미 걸었어요. 바꾸려면 취소하고 다시 걸어 주세요.");
		}
		if (balance < stake) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_BET, hash);
		long betId = tables.insertBet(request.roundId(), seat, "CRASH", stake);
		crash.insertCrashBet(betId, auto);
		balance -= stake;
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, betId, ChipTransactionType.BET_DEBIT, -stake, balance);
		PlaceResponse response = new PlaceResponse(request.requestId(), request.roundId(), stake, auto, balance);
		requests.complete(actionRequestId, response);
		notifier.tableChanged(GAME);
		return response;
	}

	/** 베팅 마감 전에 이번 판 베팅을 물린다. */
	@Transactional
	public PlaceResponse cancel(long userId, RoundRequest request) {
		requireRequest(request);
		String hash = RequestHash.of(ACTION_CANCEL, "roundId=" + request.roundId());
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_CANCEL, hash, PlaceResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		CrashRepository.Table table = crash.lockShared();
		requireRound(table, request.roundId());
		if (!table.open()) {
			throw ApiException.conflict("BETTING_CLOSED", "베팅 시간이 끝나 취소할 수 없어요.");
		}
		CrashRepository.Bet bet = crash.bets(request.roundId(), userId).stream().findFirst()
				.orElseThrow(() -> ApiException.conflict("NO_BET", "이번 판에 건 칩이 없어요."));
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_CANCEL, hash);
		tables.refundBet(bet.id());
		balance += bet.stake();
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, bet.id(), ChipTransactionType.REFUND, bet.stake(), balance);
		PlaceResponse response = new PlaceResponse(request.requestId(), request.roundId(), bet.stake(), bet.autoCashout(), balance);
		requests.complete(actionRequestId, response);
		notifier.tableChanged(GAME);
		return response;
	}

	/** 배수가 오르는 동안 지금(DB 시각) 배수로 멈춰 받는다. 이미 터졌으면 CRASHED. */
	@Transactional
	public CashoutResponse cashout(long userId, RoundRequest request) {
		requireRequest(request);
		String hash = RequestHash.of(ACTION_CASHOUT, "roundId=" + request.roundId());
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), ACTION_CASHOUT, hash, CashoutResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		CrashRepository.Table table = crash.lockShared();
		requireRound(table, request.roundId());
		CrashRepository.Bet bet = crash.bets(request.roundId(), userId).stream().findFirst()
				.orElseThrow(() -> ApiException.conflict("NO_BET", "이번 판에 건 칩이 없어요."));
		if (!"ACCEPTED".equals(bet.status())) {
			throw ApiException.conflict("ALREADY_CASHED_OUT", bet.cashout() != null
					? "이미 " + bet.cashout().toPlainString() + "배에 멈췄어요." : "이번 판은 이미 끝났어요.");
		}
		if ("BETTING".equals(table.phase())) {
			throw ApiException.conflict("NOT_RUNNING", "아직 출발 전이에요. 배수가 오르기 시작하면 멈출 수 있어요.");
		}
		if (!"RUNNING".equals(table.phase()) || table.due()) {
			throw ApiException.conflict("CRASHED", "이미 터졌어요.");
		}
		BigDecimal multiplier = CrashRules.multiplierAt(table.elapsed());
		long payout = CrashRules.payout(bet.stake(), multiplier);
		long actionRequestId = requests.begin(userId, request.requestId(), ACTION_CASHOUT, hash);
		crash.settle(bet.id(), multiplier.compareTo(BigDecimal.ONE) > 0 ? "WIN" : "PUSH", payout, multiplier);
		balance += payout;
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, bet.id(), ChipTransactionType.SETTLEMENT, payout, balance);
		CashoutResponse response = new CashoutResponse(request.requestId(), request.roundId(), multiplier, payout, balance);
		requests.complete(actionRequestId, response);
		notifier.tableChanged(GAME);
		return response;
	}

	private static void requireRequest(RoundRequest request) {
		if (request.requestId() == null || request.roundId() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, roundId가 필요합니다.");
		}
	}

	private static void requireRound(CrashRepository.Table table, long roundId) {
		if (table.roundId() == null || table.roundId() != roundId) {
			throw ApiException.conflict("STALE_ROUND", "판이 바뀌었어요. 지금 판을 다시 확인해 주세요.");
		}
	}

	/** 베팅 마감 시각이 지났으면 배수를 올리기 시작한다(진행 중인 베팅 요청이 끝날 때까지 기다림). 시작했으면 true. */
	@Transactional
	public boolean start() {
		CrashRepository.Table table = crash.lock();
		if (!"BETTING".equals(table.phase()) || !table.due()) {
			return false;
		}
		crash.markStarted(table.roundId());
		crash.setPhase("RUNNING", table.roundId(), null);
		notifier.tableChanged(GAME);
		return true;
	}

	/** 자동 멈춤 배수에 닿은 베팅을 그 배수로 정산한다(터지기 전, 서버가 짧은 간격으로 부른다). */
	@Transactional
	public void autoCashout() {
		CrashRepository.Table peek = crash.find();
		if (!"RUNNING".equals(peek.phase()) || peek.due() || peek.elapsed() == null) {
			return;
		}
		List<Long> userIds = crash.autoCashoutUserIds(peek.roundId(), CrashRules.multiplierAt(peek.elapsed()));
		if (userIds.isEmpty()) {
			return;
		}
		Map<Long, Long> balances = lockUsers(userIds);
		CrashRepository.Table table = crash.lock();
		if (!"RUNNING".equals(table.phase()) || !peek.roundId().equals(table.roundId())) {
			return;
		}
		BigDecimal now = CrashRules.multiplierAt(table.elapsed());
		long roundId = table.roundId();
		boolean paid = false;
		for (CrashRepository.Bet bet : crash.bets(roundId, null)) {
			if ("ACCEPTED".equals(bet.status()) && balances.containsKey(bet.userId()) && bet.autoCashout() != null
					&& bet.autoCashout().compareTo(now) <= 0 && CrashRules.autoWins(bet.autoCashout(), table.crashPoint())) {
				paid |= pay(bet, roundId, "WIN", bet.autoCashout(), balances);
			}
		}
		if (paid) {
			notifier.tableChanged(GAME);
		}
	}

	/** 터지는 시각이 지난 판을 끝낸다. 남은 자동 멈춤은 터진 배수보다 낮으면 이기고, 100배에 닿은 판은 남은 사람 모두 100배다. */
	@Transactional
	public void crash() {
		CrashRepository.Table peek = crash.find();
		if (!"RUNNING".equals(peek.phase()) || !peek.due()) {
			return;
		}
		List<Long> userIds = crash.bets(peek.roundId(), null).stream().filter(b -> "ACCEPTED".equals(b.status()))
				.map(CrashRepository.Bet::userId).distinct().sorted().toList();
		Map<Long, Long> balances = lockUsers(userIds);
		CrashRepository.Table table = crash.lock();
		if (!"RUNNING".equals(table.phase()) || !table.due() || !peek.roundId().equals(table.roundId())) {
			return;
		}
		long roundId = table.roundId();
		BigDecimal point = table.crashPoint();
		boolean max = point.compareTo(CrashRules.MAX) == 0;
		for (CrashRepository.Bet bet : crash.bets(roundId, null)) {
			if (!"ACCEPTED".equals(bet.status())) {
				continue;
			}
			if (bet.autoCashout() != null && CrashRules.autoWins(bet.autoCashout(), point)) {
				pay(bet, roundId, "WIN", bet.autoCashout(), balances);
			}
			else if (max) {
				pay(bet, roundId, "WIN", CrashRules.MAX, balances);
			}
			else {
				crash.settle(bet.id(), "LOSE", 0, null);
			}
		}
		crash.markCrashed(roundId);
		sessions.settleRound(roundId);
		crash.setPhase("SHOWING", roundId, (double) SHOW_SECONDS);
		notifier.tableChanged(GAME);
	}

	private Map<Long, Long> lockUsers(List<Long> sortedUserIds) {
		Map<Long, Long> balances = new HashMap<>();
		for (long id : sortedUserIds) {
			balances.put(id, users.lockBalance(id).orElseThrow(ChipService::userNotFound));
		}
		return balances;
	}

	private boolean pay(CrashRepository.Bet bet, long roundId, String outcome, BigDecimal multiplier, Map<Long, Long> balances) {
		long payout = CrashRules.payout(bet.stake(), multiplier);
		if (!crash.settle(bet.id(), outcome, payout, multiplier)) {
			return false;
		}
		long userId = bet.userId();
		long balance = balances.get(userId) + payout;
		balances.put(userId, balance);
		long actionRequestId = requests.begin(userId, UUID.randomUUID(), ACTION_SETTLE,
				RequestHash.of(ACTION_SETTLE, "roundId=" + roundId, "betId=" + bet.id()));
		users.updateBalance(userId, balance);
		transactions.insert(userId, actionRequestId, bet.id(), ChipTransactionType.SETTLEMENT, payout, balance);
		requests.complete(actionRequestId, Map.of("roundId", roundId, "multiplier", multiplier, "payout", payout));
		return true;
	}

	/** 쉬는 테이블이나 결과 보여 주기가 끝난 테이블에서 다음 판을 연다. 보는 사람이 없으면 쉰다(IDLE). */
	@Transactional
	public void advance(int watchers) {
		CrashRepository.Table table = crash.lock();
		boolean showingDone = "SHOWING".equals(table.phase()) && table.due();
		if (!showingDone && !"IDLE".equals(table.phase())) {
			return;
		}
		if (watchers <= 0) {
			if (showingDone) {
				crash.setPhase("IDLE", table.roundId(), null);
				notifier.tableChanged(GAME);
			}
			return;
		}
		int roundNo = sessions.lastRoundNo(table.sessionId()) + 1;
		long roundId = sessions.createRound(table.sessionId(), roundNo, CrashRules.rulesSnapshot());
		crash.insertRound(roundId, CrashRules.crashPoint(random));
		crash.setPhase("BETTING", roundId, (double) BETTING_SECONDS);
		notifier.tableChanged(GAME);
	}
}
