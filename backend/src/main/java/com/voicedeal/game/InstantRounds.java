package com.voicedeal.game;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.voicedeal.chip.ChipLedger;
import com.voicedeal.chip.ChipService;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.user.UserRepository;

/**
 * 한 요청에서 결과까지 끝나는 1인 게임(룰렛·슬롯·다이사이·너구리 찾기·스퀴즈)의 공통 순서. 게임은 요청 검사·해시를 마친 뒤
 * {@link #play}를 부르고, 결과 계산과 결과 표 저장·응답 만들기만 넘긴다.
 *
 * <p>순서: 회원 잠금 → 재전송 확인 → 포커 앉음 확인 → 자리 찾기·만들기 → 세션 잠금 → 판 번호·잔액 확인 → 요청 기록 시작 →
 * 결과 계산 → 정산된 판·베팅 넣기 → 결과 표 → 칩 이동(자리마다 BET_DEBIT, 그다음 이긴 자리마다 SETTLEMENT, 잔액 쓰기는 한 번)
 * → 요청 완료. 잠금 순서는 회원 → 세션 → 판(새로 생성)이다. 검사에서 실패하면 아무것도 바꾸지 않는다.
 *
 * <p>호출하는 메서드에 @Transactional이 있어야 한다.
 */
@Component
@Profile("!skeleton")
public class InstantRounds {

	/** 요청 검사를 마친 한 판 요청. totalStake는 모든 자리 금액 합(잔액 검사에 쓴다). */
	public record Request(UUID requestId, String action, String gameType, String hash, int expectedRoundNo,
			long totalStake, String rulesSnapshot) {
	}

	/** 정산된 베팅 한 줄. outcome은 bets.outcome에 들어가는 값(WIN·LOSE·PUSH)이다. payout 0이면 지급 거래를 만들지 않는다. */
	public record Bet(String target, long stake, String outcome, long payout) {
	}

	@FunctionalInterface
	public interface ResponseFactory<R> {
		R create(long roundId, int roundNo, long balanceAfter);
	}

	/**
	 * 게임이 계산한 결과. bets는 차감 순서이자 지급 순서다. saveResult는 판 번호(roundId)를 받아 게임별 결과 표에 넣는다.
	 */
	public record Outcome<R>(List<Bet> bets, LongConsumer saveResult, ResponseFactory<R> response) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final GameSessionRepository sessions;
	private final InstantRoundRepository rounds;
	private final ChipLedger ledger;

	public InstantRounds(UserRepository users, IdempotentRequests requests, GameSessionRepository sessions,
			InstantRoundRepository rounds, ChipLedger ledger) {
		this.users = users;
		this.requests = requests;
		this.sessions = sessions;
		this.rounds = rounds;
		this.ledger = ledger;
	}

	/**
	 * 같은 요청 ID의 성공한 재전송은 판 번호와 무관하게 저장된 응답을 돌려준다. game은 새 요청일 때만, 모든 검사를 통과한 뒤 한 번
	 * 불린다(카드·주사위 같은 난수를 여기서 뽑는다).
	 */
	public <R> R play(long userId, Request request, Class<R> responseType, Supplier<Outcome<R>> game) {
		// 1. 회원 잠금 후 같은 요청 확인.
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, request.requestId(), request.action(), request.hash(), responseType);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		sessions.requireNotSeatedInSevenPoker(userId);

		// 2. 새 요청: 세션 잠금 후 상태 버전·잔액 검증.
		GameSessionRepository.Seat seat = sessions.findOpenSeat(userId, request.gameType())
				.orElseGet(() -> sessions.createSession(userId, request.gameType()));
		sessions.lockSession(seat.sessionId());
		int lastRoundNo = sessions.lastRoundNo(seat.sessionId());
		if (lastRoundNo != request.expectedRoundNo()) {
			throw ApiException.conflict("STALE_STATE", "게임 상태가 바뀌었습니다. 최신 상태를 다시 불러오세요.");
		}
		if (balance < request.totalStake()) {
			throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
		}

		// 3. 접수 → 결과 → 정산된 판·베팅 → 칩 이동 → 요청 결과 저장.
		long actionRequestId = requests.begin(userId, request.requestId(), request.action(), request.hash());
		Outcome<R> outcome = game.get();
		int roundNo = lastRoundNo + 1;
		long roundId = rounds.insertSettledRound(seat.sessionId(), roundNo, request.rulesSnapshot());
		List<ChipLedger.Move> debits = new ArrayList<>();
		List<ChipLedger.Move> payouts = new ArrayList<>();
		for (Bet bet : outcome.bets()) {
			long betId = rounds.insertSettledBet(roundId, seat.sessionPlayerId(), bet.target(), bet.stake(),
					bet.outcome(), bet.payout());
			debits.add(ChipLedger.Move.debit(betId, ChipTransactionType.BET_DEBIT, bet.stake()));
			// 지급 0은 거래를 만들지 않는다(ChipLedger가 건너뛴다).
			payouts.add(ChipLedger.Move.credit(betId, ChipTransactionType.SETTLEMENT, bet.payout()));
		}
		outcome.saveResult().accept(roundId);
		debits.addAll(payouts);
		balance = ledger.apply(userId, balance, actionRequestId, debits);

		R response = outcome.response().create(roundId, roundNo, balance);
		requests.complete(actionRequestId, response);
		return response;
	}
}
