package com.voicedeal.crash;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.RequestHash;
import com.voicedeal.livetable.LiveTableSupport;
import com.voicedeal.livetable.PhasedTable;
import com.voicedeal.livetable.RoundTableRepository;
import com.voicedeal.livetable.RoundTableService;

/**
 * 크래시 공유 테이블. 서버가 판을 계속 진행한다: 베팅 10초 → 배수 상승 → 터짐 → 결과 4초 → 다음 판(보는 사람이 없으면 쉼).
 * 배수가 오르는 동안 "멈추기"를 누르면 그 순간(DB 시각) 배수로 바로 받는다. 자동 멈춤은 없다(2026-11-03 사용자 결정 "자동멈춤은 없애고").
 *
 * 걸기·취소·판 진행·잠금 순서는 경주와 같은 {@link RoundTableService}가 맡는다. 멈추기도 사용자 → 테이블(공유 잠금) 순서이고,
 * 같은 베팅은 사용자 잠금 아래에서 ACCEPTED일 때만 정산하므로 두 번 지급하지 않는다.
 */
@Service
@Profile("!skeleton")
public class CrashService extends RoundTableService<CrashRepository.Table, CrashRepository.Bet> {

	public static final String GAME = "CRASH";
	static final String ACTION_BET = "CRASH_BET";
	static final String ACTION_CASHOUT = "CRASH_CASHOUT";
	public static final int BETTING_SECONDS = 10;
	/** 터진 뒤 결과를 보여 주는 시간. */
	public static final int SHOW_SECONDS = 4;
	static final int HISTORY = 20;
	static final int PLAYER_LIMIT = 30;
	static final long MIN_STAKE = 100;

	public record PlaceRequest(UUID requestId, Long roundId, Long stake) {
	}

	public record RoundRequest(UUID requestId, Long roundId) {
	}

	public record PlaceResponse(UUID requestId, long roundId, long stake, long balanceAfter) {
	}

	public record CashoutResponse(UUID requestId, long roundId, BigDecimal multiplier, long payout, long balanceAfter) {
	}

	/** 내 베팅. cashout·payout·outcome은 멈췄거나 정산된 뒤에만 있다. */
	public record MyBet(long stake, BigDecimal cashout, String outcome, Long payout) {
	}

	/** 이번 판 건 사람. */
	public record PlayerBet(String nickname, String nameFrame, String nameColor, long stake, BigDecimal cashout, String outcome, boolean me) {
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

	/** 모든 사람에게 같은 부분(판 번호·참가자 앞 30명과 수·기록). */
	private record Shared(Integer roundNo, RoundTableRepository.Page<CrashRepository.Bet> players, List<BigDecimal> history) {
	}

	private final CrashRepository crash;

	public CrashService(CrashRepository crash, LiveTableSupport support) {
		super(GAME, "CRASH", BETTING_SECONDS, SHOW_SECONDS, crash, support);
		this.crash = crash;
	}

	/** 테이블 상태·DB 시각·잔액 한 번, 내 베팅 한 번. 기록·참가자는 판·단계가 같으면 다시 읽지 않는다. */
	@Transactional(readOnly = true)
	public TableView view(long userId) {
		PhasedTable.ViewState<CrashRepository.Table> state = viewState(userId);
		CrashRepository.Table table = state.table();
		long balance = LiveTableSupport.balance(state);
		OffsetDateTime now = table.serverNow();
		int watchers = notifier.watchers(GAME);
		Shared shared = shared(table, t -> t.roundId() == null
				? new Shared(null, new RoundTableRepository.Page<>(List.of(), 0), crash.history(t.sessionId(), HISTORY))
				: new Shared(crash.roundNo(t.roundId()).orElse(null), crash.topBets(t.roundId(), PLAYER_LIMIT),
						crash.history(t.sessionId(), HISTORY)));
		if (table.roundId() == null) {
			return new TableView(table.phase(), null, null, table.phaseEndsAt(), null, now, BETTING_SECONDS,
					CrashRules.GROWTH, CrashRules.MAX, null, watchers, balance, null, List.of(), 0, shared.history());
		}
		long roundId = table.roundId();
		boolean shown = "SHOWING".equals(table.phase()) || "IDLE".equals(table.phase());
		CrashRepository.Bet my = myBet(roundId, userId);
		MyBet mine = my == null ? null : new MyBet(my.stake(), my.cashout(), my.outcome(), my.payout());
		List<PlayerBet> players = shared.players().bets().stream()
				.map(b -> new PlayerBet(b.nickname(), b.nameFrame(), b.nameColor(), b.stake(), b.cashout(), b.outcome(), b.userId() == userId)).toList();
		return new TableView(table.phase(), roundId, shared.roundNo(), table.phaseEndsAt(),
				table.startedAt(), now, BETTING_SECONDS, CrashRules.GROWTH, CrashRules.MAX,
				shown ? table.crashPoint() : null, watchers, balance, mine, players, shared.players().count(), shared.history());
	}

	/** 이번 판에 건다. 한 판에 한 번, 건 칩은 바로 잔액에서 빠진다. */
	@Transactional
	public PlaceResponse place(long userId, PlaceRequest request) {
		if (request.requestId() == null || request.roundId() == null || request.stake() == null) {
			throw ApiException.badRequest("INVALID_REQUEST", "requestId, roundId, stake가 필요합니다.");
		}
		long stake = request.stake();
		if (stake < MIN_STAKE || stake % MIN_STAKE != 0) {
			throw ApiException.badRequest("INVALID_BET", "100칩 이상, 100칩 단위로 걸어 주세요.");
		}
		String hash = RequestHash.of(ACTION_BET, "roundId=" + request.roundId(), "stake=" + stake);
		return placeBet(userId, request.requestId(), request.roundId(), hash, PlaceResponse.class, "CRASH", stake,
				crash::insertCrashBet, balance -> new PlaceResponse(request.requestId(), request.roundId(), stake, balance));
	}

	/** 베팅 마감 전에 이번 판 베팅을 물린다. */
	@Transactional
	public PlaceResponse cancel(long userId, RoundRequest request) {
		return cancelBet(userId, request.requestId(), request.roundId(), PlaceResponse.class,
				(bet, balance) -> new PlaceResponse(request.requestId(), request.roundId(), bet.stake(), balance));
	}

	/** 배수가 오르는 동안 지금(DB 시각) 배수로 멈춰 받는다. 이미 터졌으면 CRASHED. */
	@Transactional
	public CashoutResponse cashout(long userId, RoundRequest request) {
		requireRequest(request.requestId(), request.roundId());
		String hash = RequestHash.of(ACTION_CASHOUT, "roundId=" + request.roundId());
		long balance = support.lockBalance(userId);
		var replayed = requests.replay(userId, request.requestId(), ACTION_CASHOUT, hash, CashoutResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		CrashRepository.Table table = crash.lockShared();
		requireRound(table, request.roundId());
		CrashRepository.Bet bet = requireBet(request.roundId(), userId);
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
		balance = support.credit(userId, actionRequestId, bet.id(), ChipTransactionType.SETTLEMENT, payout, balance);
		CashoutResponse response = new CashoutResponse(request.requestId(), request.roundId(), multiplier, payout, balance);
		requests.complete(actionRequestId, response);
		notifier.tableChanged(GAME);
		return response;
	}

	/** 베팅 마감 시각이 지났으면 배수를 올리기 시작한다(진행 중인 베팅 요청이 끝날 때까지 기다림). 시작했으면 true. */
	@Transactional
	public boolean start() {
		return startRound(table -> null);
	}

	/** 터지는 시각이 지난 판을 끝낸다. 남은 사람은 지고, 100배에 닿은 판이면 남은 사람 모두 100배를 받는다. */
	@Transactional
	public void crash() {
		endRound((table, balances) -> {
			if (table.crashPoint().compareTo(CrashRules.MAX) != 0) {
				return;
			}
			long roundId = table.roundId();
			for (CrashRepository.Bet bet : crash.bets(roundId, null)) {
				if (!"ACCEPTED".equals(bet.status())) {
					continue;
				}
				long payout = CrashRules.payout(bet.stake(), CrashRules.MAX);
				if (crash.settle(bet.id(), "WIN", payout, CrashRules.MAX)) {
					pay(bet, roundId, payout, balances, Map.of("roundId", roundId, "multiplier", CrashRules.MAX, "payout", payout));
				}
			}
		});
	}

	/** 쉬는 테이블이나 결과 보여 주기가 끝난 테이블에서 다음 판을 연다. 보는 사람이 없으면 쉰다(IDLE). */
	@Transactional
	public void advance(int watchers) {
		advanceRound(watchers, CrashRules.rulesSnapshot(), roundId -> crash.insertRound(roundId, CrashRules.crashPoint(random)));
	}
}
