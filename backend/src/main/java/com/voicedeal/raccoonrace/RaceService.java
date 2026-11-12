package com.voicedeal.raccoonrace;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.common.ApiException;
import com.voicedeal.common.RequestHash;
import com.voicedeal.livetable.LiveTableSupport;
import com.voicedeal.livetable.PhasedTable;
import com.voicedeal.livetable.RoundTableRepository;
import com.voicedeal.livetable.RoundTableService;

/**
 * 너구리 경주 공유 테이블. 서버가 판을 계속 진행한다: 베팅 15초 → 경주(약 7~9초) → 결과 4초 → 다음 판(보는 사람이 없으면 쉼).
 * 한 사람 한 판에 너구리 한 마리에만 걸고, 1등을 맞히면 2.9배(원금 포함)를 받는다(2026-11-03 사용자 결정).
 * 걸기·취소·판 진행·잠금 순서는 크래시와 같은 {@link RoundTableService}가 맡는다.
 */
@Service
@Profile("!skeleton")
public class RaceService extends RoundTableService<RaceRepository.Table, RaceRepository.Bet> {

	public static final String GAME = "RACCOON_RACE";
	static final String ACTION_BET = "RACE_BET";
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

	/** 모든 사람에게 같은 부분(판 번호·참가자 앞 30명과 수·너구리별 합·기록). */
	private record Shared(Integer roundNo, RoundTableRepository.Page<RaceRepository.Bet> players, List<Long> laneTotals,
			List<Integer> history) {
	}

	private final RaceRepository race;

	public RaceService(RaceRepository race, LiveTableSupport support) {
		super(GAME, "RACE", BETTING_SECONDS, SHOW_SECONDS, race, support);
		this.race = race;
	}

	/** 테이블 상태·DB 시각·잔액 한 번, 내 베팅 한 번. 기록·참가자·너구리별 합은 판·단계가 같으면 다시 읽지 않는다. */
	@Transactional(readOnly = true)
	public TableView view(long userId) {
		PhasedTable.ViewState<RaceRepository.Table> state = viewState(userId);
		RaceRepository.Table table = state.table();
		long balance = LiveTableSupport.balance(state);
		OffsetDateTime now = table.serverNow();
		int watchers = notifier.watchers(GAME);
		Shared shared = shared(table, this::shared);
		if (table.roundId() == null) {
			return new TableView(table.phase(), null, null, table.phaseEndsAt(), null, now, BETTING_SECONDS, 2.9, null, null,
					watchers, balance, null, List.of(), 0, shared.laneTotals(), shared.history());
		}
		long roundId = table.roundId();
		boolean started = !"BETTING".equals(table.phase());
		boolean shown = "SHOWING".equals(table.phase()) || "IDLE".equals(table.phase());
		RaceRepository.Bet my = myBet(roundId, userId);
		MyBet mine = my == null ? null : new MyBet(my.lane(), my.stake(), my.outcome(), my.payout());
		List<PlayerBet> players = shared.players().bets().stream()
				.map(b -> new PlayerBet(b.nickname(), b.lane(), b.stake(), b.outcome(), b.userId() == userId)).toList();
		return new TableView(table.phase(), roundId, shared.roundNo(), table.phaseEndsAt(),
				table.startedAt(), now, BETTING_SECONDS, 2.9, started ? table.race().splits() : null,
				shown ? table.race().winner() : null, watchers, balance, mine, players, shared.players().count(),
				shared.laneTotals(), shared.history());
	}

	private Shared shared(RaceRepository.Table table) {
		List<Integer> history = race.history(table.sessionId(), HISTORY);
		if (table.roundId() == null) {
			return new Shared(null, new RoundTableRepository.Page<>(List.of(), 0), List.of(0L, 0L, 0L), history);
		}
		long[] totals = new long[RaceRules.LANES];
		support.totals(table.roundId()).forEach(t -> totals[RaceRules.lane(t.target()) - 1] += t.amount());
		return new Shared(race.roundNo(table.roundId()).orElse(null), race.topBets(table.roundId(), PLAYER_LIMIT),
				List.of(totals[0], totals[1], totals[2]), history);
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
		return placeBet(userId, request.requestId(), request.roundId(), hash, PlaceResponse.class, RaceRules.target(lane),
				stake, betId -> {
				}, balance -> new PlaceResponse(request.requestId(), request.roundId(), lane, stake, balance));
	}

	/** 베팅 마감 전에 이번 판 베팅을 물린다. */
	@Transactional
	public PlaceResponse cancel(long userId, RoundRequest request) {
		return cancelBet(userId, request.requestId(), request.roundId(), PlaceResponse.class,
				(bet, balance) -> new PlaceResponse(request.requestId(), request.roundId(), bet.lane(), bet.stake(), balance));
	}

	/** 베팅 마감 시각이 지났으면 출발한다(진행 중인 베팅 요청이 끝날 때까지 기다림). 출발했으면 true. */
	@Transactional
	public boolean start() {
		return startRound(table -> table.race().durationMs() / 1000.0);
	}

	/** 경주가 끝난 판을 정산한다. 1등에 건 사람은 2.9배를 받고 나머지는 진다. */
	@Transactional
	public void finish() {
		endRound((table, balances) -> {
			long roundId = table.roundId();
			int winner = table.race().winner();
			for (RaceRepository.Bet bet : race.bets(roundId, null)) {
				if (!"ACCEPTED".equals(bet.status()) || bet.lane() != winner) {
					continue;
				}
				long payout = RaceRules.payout(bet.stake());
				if (race.settle(bet.id(), "WIN", payout)) {
					pay(bet, roundId, payout, balances, Map.of("roundId", roundId, "lane", bet.lane(), "payout", payout));
				}
			}
		});
	}

	/** 쉬는 테이블이나 결과 보여 주기가 끝난 테이블에서 다음 판을 연다. 보는 사람이 없으면 쉰다(IDLE). */
	@Transactional
	public void advance(int watchers) {
		advanceRound(watchers, RaceRules.rulesSnapshot(), roundId -> race.insertRound(roundId, RaceRules.draw(random)));
	}
}
