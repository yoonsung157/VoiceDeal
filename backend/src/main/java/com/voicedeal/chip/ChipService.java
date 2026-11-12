package com.voicedeal.chip;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

@Service
@Profile("!skeleton")
public class ChipService {

	public static final long TOP_UP_AMOUNT = 10_000;
	public static final long TOP_UP_BELOW = 100;
	/** 무료 충전은 회원마다 하루(한국 시간 0시 기준) 이만큼만 된다(2026-11-03 사용자 결정). 관리자가 그날만 더 줄 수 있다(admin_top_up_grants). */
	public static final int TOP_UP_DAILY_LIMIT = 4;
	public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
	static final String ACTION_TOP_UP = "TOP_UP";

	/** remainingToday: 이번 충전 뒤 오늘 남은 무료 충전 횟수. */
	public record TopUpResponse(UUID requestId, long amount, long balanceAfter, int remainingToday) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final ChipTransactionRepository transactions;
	private final GameSessionRepository sessions;
	private final IdleRounds idleRounds;
	private final ChipLedger ledger;

	public ChipService(UserRepository users, IdempotentRequests requests, ChipTransactionRepository transactions,
			GameSessionRepository sessions, IdleRounds idleRounds, ChipLedger ledger) {
		this.users = users;
		this.requests = requests;
		this.transactions = transactions;
		this.sessions = sessions;
		this.idleRounds = idleRounds;
		this.ledger = ledger;
	}

	public long balance(long userId) {
		return users.findBalance(userId).orElseThrow(ChipService::userNotFound);
	}

	/** 잔액 100칩 미만이고 미정산 게임이 없을 때만 10,000칩을 더한다. 하루(한국 시간) 4번 + 관리자가 그날 더 준 횟수까지다. 방치된 판은 먼저 끝낸다. */
	@Transactional
	public TopUpResponse topUp(long userId, UUID requestId) {
		Objects.requireNonNull(requestId);
		String hash = RequestHash.of(ACTION_TOP_UP);
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, requestId, ACTION_TOP_UP, hash, TopUpResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		balance = idleRounds.closeAll(userId, balance);
		if (balance >= TOP_UP_BELOW || sessions.hasUnsettledBet(userId)) {
			throw ApiException.conflict("TOP_UP_NOT_ALLOWED", "잔액이 100칩 미만이고 진행 중인 게임이 없을 때만 충전할 수 있습니다.");
		}
		// 회원 행을 잠근 뒤 세므로 동시에 눌러도 하루 횟수를 넘지 못한다.
		int used = transactions.countTopUpsSince(userId, todayStart());
		int limit = TOP_UP_DAILY_LIMIT + transactions.topUpBonusOn(userId, LocalDate.now(SEOUL));
		if (used >= limit) {
			throw ApiException.conflict("TOP_UP_DAILY_LIMIT", "오늘 무료 충전 " + limit + "번을 모두 썼어요. 한국 시간 0시에 다시 채워져요.");
		}

		long actionRequestId = requests.begin(userId, requestId, ACTION_TOP_UP, hash);
		long after = ledger.credit(userId, balance, TOP_UP_AMOUNT, actionRequestId, null, ChipTransactionType.TOP_UP);
		TopUpResponse response = new TopUpResponse(requestId, TOP_UP_AMOUNT, after, limit - used - 1);
		requests.complete(actionRequestId, response);
		return response;
	}

	public static OffsetDateTime todayStart() {
		return LocalDate.now(SEOUL).atStartOfDay(SEOUL).toOffsetDateTime();
	}

	public static ApiException userNotFound() {
		return ApiException.notFound("USER_NOT_FOUND", "사용자를 찾을 수 없습니다.");
	}
}
