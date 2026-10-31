package com.voicedeal.user;

import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.chip.ChipTransactionType;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;

@Service
@Profile("!skeleton")
public class UserService {

	public static final long INITIAL_GRANT = 10_000;
	static final String ACTION_SIGN_UP = "SIGN_UP";

	public record CreatedUser(long userId, String nickname, long balance) {
	}

	private final UserRepository users;
	private final IdempotentRequests requests;
	private final ChipTransactionRepository transactions;

	public UserService(UserRepository users, IdempotentRequests requests, ChipTransactionRepository transactions) {
		this.users = users;
		this.requests = requests;
		this.transactions = transactions;
	}

	/** 사용자 생성과 초기 10,000칩 지급·완료 요청·거래 기록을 한 트랜잭션으로 처리한다. */
	@Transactional
	public CreatedUser create(String nickname) {
		String name = nickname == null ? "" : nickname.strip();
		if (name.isEmpty() || name.length() > 30) {
			throw ApiException.badRequest("INVALID_NICKNAME", "닉네임은 1~30자여야 합니다.");
		}
		long userId = users.create(name);
		long requestId = requests.begin(userId, UUID.randomUUID(), ACTION_SIGN_UP,
				RequestHash.of(ACTION_SIGN_UP, "nickname=" + name));
		users.updateBalance(userId, INITIAL_GRANT);
		transactions.insert(userId, requestId, null, ChipTransactionType.INITIAL_GRANT, INITIAL_GRANT, INITIAL_GRANT);
		CreatedUser created = new CreatedUser(userId, name, INITIAL_GRANT);
		requests.complete(requestId, created);
		return created;
	}
}
