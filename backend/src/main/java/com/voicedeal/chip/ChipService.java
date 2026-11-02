package com.voicedeal.chip;

import java.util.Objects;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.blackjack.BlackjackService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;
import com.voicedeal.videopoker.VideoPokerService;

@Service
@Profile("!skeleton")
public class ChipService {

	public static final long TOP_UP_AMOUNT = 10_000;
	public static final long TOP_UP_BELOW = 100;
	static final String ACTION_TOP_UP = "TOP_UP";

	public record TopUpResponse(UUID requestId, long amount, long balanceAfter) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final ChipTransactionRepository transactions;
	private final GameSessionRepository sessions;
	private final BlackjackService blackjack;
	private final VideoPokerService videoPoker;

	public ChipService(UserRepository users, IdempotentRequests requests, ChipTransactionRepository transactions,
			GameSessionRepository sessions, BlackjackService blackjack, VideoPokerService videoPoker) {
		this.users = users;
		this.requests = requests;
		this.transactions = transactions;
		this.sessions = sessions;
		this.blackjack = blackjack;
		this.videoPoker = videoPoker;
	}

	public long balance(long userId) {
		return users.findBalance(userId).orElseThrow(ChipService::userNotFound);
	}

	/** 잔액 100칩 미만이고 미정산 게임이 없을 때만 10,000칩을 더한다. 횟수 제한은 없다. 방치된 블랙잭·비디오 포커 판은 먼저 끝낸다. */
	@Transactional
	public TopUpResponse topUp(long userId, UUID requestId) {
		Objects.requireNonNull(requestId);
		String hash = RequestHash.of(ACTION_TOP_UP);
		long balance = users.lockBalance(userId).orElseThrow(ChipService::userNotFound);
		var replayed = requests.replay(userId, requestId, ACTION_TOP_UP, hash, TopUpResponse.class);
		if (replayed.isPresent()) {
			return replayed.get();
		}
		balance = blackjack.closeIdleRound(userId, balance);
		balance = videoPoker.closeIdleRound(userId, balance);
		if (balance >= TOP_UP_BELOW || sessions.hasUnsettledBet(userId)) {
			throw ApiException.conflict("TOP_UP_NOT_ALLOWED", "잔액이 100칩 미만이고 진행 중인 게임이 없을 때만 충전할 수 있습니다.");
		}

		long actionRequestId = requests.begin(userId, requestId, ACTION_TOP_UP, hash);
		long after = balance + TOP_UP_AMOUNT;
		users.updateBalance(userId, after);
		transactions.insert(userId, actionRequestId, null, ChipTransactionType.TOP_UP, TOP_UP_AMOUNT, after);
		TopUpResponse response = new TopUpResponse(requestId, TOP_UP_AMOUNT, after);
		requests.complete(actionRequestId, response);
		return response;
	}

	public static ApiException userNotFound() {
		return ApiException.notFound("USER_NOT_FOUND", "사용자를 찾을 수 없습니다.");
	}
}
