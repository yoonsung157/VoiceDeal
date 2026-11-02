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
	/** 로그인할 수 없는 비밀번호 표식. '!'로 시작해 어떤 인코더 형식과도 맞지 않는다(V5 마이그레이션과 같음). */
	static final String NO_LOGIN_PASSWORD = "!dev-user-no-login";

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

	/** dev 프로필 전용 개발용 사용자. 로그인할 수 없고 X-Dev-User-Id 헤더로만 쓴다. */
	@Transactional
	public CreatedUser create(String nickname) {
		String name = nickname == null ? "" : nickname.strip();
		if (name.isEmpty() || name.length() > 30) {
			throw ApiException.badRequest("INVALID_NICKNAME", "닉네임은 1~30자여야 합니다.");
		}
		String loginId = "dev_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
		return register(loginId, name, NO_LOGIN_PASSWORD);
	}

	/**
	 * 사용자 생성과 초기 10,000칩 지급·완료 요청·거래 기록을 한 트랜잭션으로 처리한다. 입력 검증은 호출자가 한다.
	 * 아이디가 이미 있으면 DuplicateKeyException이 그대로 전달된다.
	 */
	@Transactional
	public CreatedUser register(String loginId, String nickname, String passwordHash) {
		long userId = users.create(loginId, nickname, passwordHash);
		long requestId = requests.begin(userId, UUID.randomUUID(), ACTION_SIGN_UP,
				RequestHash.of(ACTION_SIGN_UP, "loginId=" + loginId, "nickname=" + nickname));
		users.updateBalance(userId, INITIAL_GRANT);
		transactions.insert(userId, requestId, null, ChipTransactionType.INITIAL_GRANT, INITIAL_GRANT, INITIAL_GRANT);
		CreatedUser created = new CreatedUser(userId, nickname, INITIAL_GRANT);
		requests.complete(requestId, created);
		return created;
	}
}
