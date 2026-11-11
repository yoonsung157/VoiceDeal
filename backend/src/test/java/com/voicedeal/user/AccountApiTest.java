package com.voicedeal.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class AccountApiTest extends PostgresIntegrationTest {

	private static final String PASSWORD = "correct-horse";

	@Test
	void signupGrantsInitialChipsRecordsTheGrantAndLogsIn() throws Exception {
		String loginId = uniqueLoginId();
		ApiClient client = newClient().primeCsrf();
		client.get("/api/me").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		client.post("/api/auth/signup", signup(loginId.toUpperCase(), PASSWORD, "  테스터  "))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.loginId").value(loginId))
			.andExpect(jsonPath("$.nickname").value("테스터"))
			.andExpect(jsonPath("$.balance").value(10_000))
			.andExpect(jsonPath("$.passwordHash").doesNotExist());
		client.get("/api/me").andExpect(status().isOk()).andExpect(jsonPath("$.loginId").value(loginId));

		long userId = userId(loginId);
		Map<String, Object> grant = jdbc.sql("""
				SELECT t.type, t.amount, t.balance_after, t.bet_id, r.action_type
				FROM chip_transactions t JOIN action_requests r ON r.id = t.action_request_id
				WHERE t.user_id = :userId""").param("userId", userId).query().singleRow();
		assertThat(grant).containsEntry("type", "INITIAL_GRANT").containsEntry("amount", 10_000L)
			.containsEntry("balance_after", 10_000L).containsEntry("action_type", "SIGN_UP");
		assertThat(grant.get("bet_id")).isNull();

		String hash = jdbc.sql("SELECT password_hash FROM users WHERE id = :id").param("id", userId).query(String.class).single();
		assertThat(hash).startsWith("{bcrypt}").doesNotContain(PASSWORD);
	}

	@Test
	void sessionCookieIsHttpOnlySecureAndLaxAndStoredInTheDatabase() throws Exception {
		String loginId = uniqueLoginId();
		ApiClient client = newClient().primeCsrf();
		String setCookie = client.post("/api/auth/signup", signup(loginId, PASSWORD, "쿠키"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getHeaders("Set-Cookie").stream()
			.filter(header -> header.startsWith("SESSION=")).findFirst().orElseThrow();
		assertThat(setCookie).contains("HttpOnly").contains("Secure").containsIgnoringCase("SameSite=Lax").contains("Max-Age=604800");

		Integer sessions = jdbc.sql("SELECT count(*) FROM spring_session WHERE principal_name = :name")
			.param("name", Long.toString(userId(loginId))).query(Integer.class).single();
		assertThat(sessions).isEqualTo(1);
	}

	@Test
	void duplicateLoginIdIsRejectedIgnoringCase() throws Exception {
		String loginId = uniqueLoginId();
		newClient().primeCsrf().post("/api/auth/signup", signup(loginId, PASSWORD, "첫째")).andExpect(status().isCreated());
		newClient().primeCsrf().post("/api/auth/signup", signup(loginId.toUpperCase(), PASSWORD, "둘째"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("LOGIN_ID_TAKEN"));
		assertThat(jdbc.sql("SELECT count(*) FROM users WHERE login_id = :loginId").param("loginId", loginId)
			.query(Integer.class).single()).isEqualTo(1);
	}

	@ParameterizedTest(name = "{0}/{1}/{2} -> {3}")
	@CsvSource(delimiter = '|', value = {
		"abc            | correct-horse | 닉   | INVALID_LOGIN_ID",
		"has-dash       | correct-horse | 닉   | INVALID_LOGIN_ID",
		"has space      | correct-horse | 닉   | INVALID_LOGIN_ID",
		"abcdefghijklmnopqrstu | correct-horse | 닉 | INVALID_LOGIN_ID",
		"valid_id       | short7!       | 닉   | INVALID_PASSWORD",
		"valid_id       | correct-horse | ' '  | INVALID_NICKNAME",
		"valid_id       | correct-horse | 1234567890123456789012345678901 | INVALID_NICKNAME"
	})
	void invalidSignupInputIsRejectedWithoutCreatingAUser(String loginId, String password, String nickname, String code) throws Exception {
		int before = userCount();
		newClient().primeCsrf().post("/api/auth/signup", signup(loginId, password, nickname))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value(code));
		assertThat(userCount()).isEqualTo(before);
	}

	@Test
	void passwordLongerThanBcryptLimitIsRejected() throws Exception {
		newClient().primeCsrf().post("/api/auth/signup", signup(uniqueLoginId(), "가".repeat(25), "닉"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_PASSWORD"));
	}

	@Test
	void stateChangingRequestWithoutCsrfHeaderIsForbidden() throws Exception {
		int before = userCount();
		newClient().primeCsrf().withoutCsrfHeader().post("/api/auth/signup", signup(uniqueLoginId(), PASSWORD, "닉"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		assertThat(userCount()).isEqualTo(before);
	}

	@Test
	void loginRotatesTheSessionAndLogoutEndsIt() throws Exception {
		String loginId = uniqueLoginId();
		newClient().primeCsrf().post("/api/auth/signup", signup(loginId, PASSWORD, "닉")).andExpect(status().isCreated());

		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/login", login(loginId, "wrong-password"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("LOGIN_FAILED"));
		client.post("/api/auth/login", login("no_such_user", PASSWORD)).andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("LOGIN_FAILED"));
		Cookie before = client.cookie("SESSION");
		client.post("/api/auth/login", login(" " + loginId.toUpperCase() + " ", PASSWORD))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.balance").value(10_000));
		assertThat(client.cookie("SESSION").getValue()).isNotEqualTo(before == null ? null : before.getValue());
		client.get("/api/me").andExpect(status().isOk());

		client.post("/api/auth/logout", null).andExpect(status().isNoContent());
		client.primeCsrf().get("/api/me").andExpect(status().isUnauthorized());
	}

	@Test
	void malformedOrHugeLoginIdsFailWithoutBeingCountedOrLocking() throws Exception {
		// 형식이 틀린 아이디는 같은 LOGIN_FAILED로 거절하고 실패 기록(메모리)에 남기지 않는다(2026-11-11 점검: 큰 아이디로 메모리 채우기).
		ApiClient client = newClient().primeCsrf();
		String huge = "a".repeat(100_000);
		for (String bad : new String[] { huge, "ab", "has space", "한글아이디", "x".repeat(21) }) {
			for (int i = 0; i <= LoginAttemptLimiter.MAX_FAILURES; i++) {
				client.post("/api/auth/login", login(bad, PASSWORD))
					.andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value("LOGIN_FAILED"));
			}
		}
	}

	@Test
	void repeatedFailuresLockLoginEvenWithTheRightPassword() throws Exception {
		String loginId = uniqueLoginId();
		newClient().primeCsrf().post("/api/auth/signup", signup(loginId, PASSWORD, "닉")).andExpect(status().isCreated());
		ApiClient client = newClient().primeCsrf();
		for (int i = 0; i < LoginAttemptLimiter.MAX_FAILURES; i++) {
			client.post("/api/auth/login", login(loginId, "wrong-password")).andExpect(status().isUnauthorized());
		}
		client.post("/api/auth/login", login(loginId, PASSWORD))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("LOGIN_LOCKED"));
	}

	@Test
	void nicknameCanBeChanged() throws Exception {
		ApiClient client = signedUpClient(uniqueLoginId());
		client.patch("/api/me/nickname", "{\"nickname\":\"  새 이름 \"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.nickname").value("새 이름"));
		client.patch("/api/me/nickname", "{\"nickname\":\"\"}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_NICKNAME"));
		client.get("/api/me").andExpect(jsonPath("$.nickname").value("새 이름"));
	}

	@Test
	void passwordChangeKeepsThisSessionAndEndsOtherDevices() throws Exception {
		String loginId = uniqueLoginId();
		ApiClient phone = signedUpClient(loginId);
		ApiClient laptop = newClient().primeCsrf();
		laptop.post("/api/auth/login", login(loginId, PASSWORD)).andExpect(status().isOk());

		phone.post("/api/me/password", passwordChange("wrong-password", "new-password-1"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("WRONG_PASSWORD"));
		phone.post("/api/me/password", passwordChange(PASSWORD, "short")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_PASSWORD"));
		laptop.get("/api/me").andExpect(status().isOk());

		phone.post("/api/me/password", passwordChange(PASSWORD, "new-password-1")).andExpect(status().isNoContent());
		phone.get("/api/me").andExpect(status().isOk());
		laptop.get("/api/me").andExpect(status().isUnauthorized());

		newClient().primeCsrf().post("/api/auth/login", login(loginId, PASSWORD)).andExpect(status().isUnauthorized());
		newClient().primeCsrf().post("/api/auth/login", login(loginId, "new-password-1")).andExpect(status().isOk());
	}

	@Test
	void withdrawalDisablesTheAccountButKeepsItsChipHistory() throws Exception {
		String loginId = uniqueLoginId();
		ApiClient client = signedUpClient(loginId);
		ApiClient other = newClient().primeCsrf();
		other.post("/api/auth/login", login(loginId, PASSWORD)).andExpect(status().isOk());
		long userId = userId(loginId);

		client.delete("/api/me", "{\"password\":\"wrong-password\"}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("WRONG_PASSWORD"));
		client.get("/api/me").andExpect(status().isOk());

		client.delete("/api/me", "{\"password\":\"" + PASSWORD + "\"}").andExpect(status().isNoContent());
		client.primeCsrf().get("/api/me").andExpect(status().isUnauthorized());
		other.get("/api/me").andExpect(status().isUnauthorized());
		newClient().primeCsrf().post("/api/auth/login", login(loginId, PASSWORD)).andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("LOGIN_FAILED"));
		newClient().primeCsrf().post("/api/auth/signup", signup(loginId, PASSWORD, "다시")).andExpect(status().isConflict());

		Map<String, Object> row = jdbc.sql("SELECT status, withdrawn_at FROM users WHERE id = :id").param("id", userId).query().singleRow();
		assertThat(row.get("status")).isEqualTo("WITHDRAWN");
		assertThat(row.get("withdrawn_at")).isNotNull();
		List<String> types = jdbc.sql("SELECT type FROM chip_transactions WHERE user_id = :id").param("id", userId).query(String.class).list();
		assertThat(types).containsExactly("INITIAL_GRANT");
		assertThat(jdbc.sql("SELECT count(*) FROM spring_session WHERE principal_name = :name")
			.param("name", Long.toString(userId)).query(Integer.class).single()).isZero();
	}

	@Test
	void devUserHeaderAndDevUserApiAreIgnoredOutsideTheDevProfile() throws Exception {
		String loginId = uniqueLoginId();
		signedUpClient(loginId);
		long userId = userId(loginId);
		mvc.perform(get("/api/chips/balance").header(DevHeaderAuthenticationFilter.HEADER, userId))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		newClient().primeCsrf().post("/api/dev/users", "{\"nickname\":\"침입\"}").andExpect(status().isUnauthorized());
	}

	@Test
	void signedInUserCanUseTheGameApis() throws Exception {
		ApiClient client = signedUpClient(uniqueLoginId());
		client.get("/api/chips/balance").andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(10_000));
		client.get("/api/baccarat/table").andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(10_000));
		client.post("/api/chips/top-up", "{\"requestId\":\"" + java.util.UUID.randomUUID() + "\"}")
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOP_UP_NOT_ALLOWED"));
	}

	@Test
	void healthStaysPublic() throws Exception {
		newClient().get("/api/health").andExpect(status().isOk());
		newClient().get("/actuator/health").andExpect(status().isOk());
	}

	@Test
	void sameAddressCanCreateOnlyOneAccountPerDay() throws Exception {
		int n = java.util.concurrent.ThreadLocalRandom.current().nextInt(1, 255);
		String ip = "198.51.100." + n;
		String first = uniqueLoginId();
		newClient().fromAddress(ip).primeCsrf().post("/api/auth/signup", signup(first, PASSWORD, "첫째")).andExpect(status().isCreated());
		assertThat(jdbc.sql("SELECT signup_ip FROM users WHERE login_id = :id").param("id", first).query(String.class).single()).isEqualTo(ip);

		// 탈퇴해도 그 주소의 하루 몫은 돌아오지 않는다.
		jdbc.sql("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = now() WHERE login_id = :id").param("id", first).update();
		String second = uniqueLoginId();
		newClient().fromAddress(ip).primeCsrf().post("/api/auth/signup", signup(second, PASSWORD, "둘째"))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("SIGNUP_IP_LIMIT"));
		assertThat(jdbc.sql("SELECT count(*) FROM users WHERE login_id = :id").param("id", second).query(Integer.class).single()).isZero();

		// 다른 주소는 되고, 24시간이 지나면 같은 주소도 된다.
		newClient().fromAddress("198.51.100." + (n % 254 + 1)).primeCsrf().post("/api/auth/signup", signup(uniqueLoginId(), PASSWORD, "옆집"))
			.andExpect(status().isCreated());
		jdbc.sql("UPDATE users SET created_at = now() - interval '25 hours' WHERE login_id = :id").param("id", first).update();
		newClient().fromAddress(ip).primeCsrf().post("/api/auth/signup", signup(second, PASSWORD, "둘째")).andExpect(status().isCreated());
	}

	@Test
	void ipv6AddressesShareTheirSlash64() throws Exception {
		String prefix = "2001:db8:" + Integer.toHexString(java.util.concurrent.ThreadLocalRandom.current().nextInt(1, 0xffff)) + ":1::";
		newClient().fromAddress(prefix + "a").primeCsrf().post("/api/auth/signup", signup(uniqueLoginId(), PASSWORD, "육"))
			.andExpect(status().isCreated());
		newClient().fromAddress(prefix + "b:c").primeCsrf().post("/api/auth/signup", signup(uniqueLoginId(), PASSWORD, "육둘"))
			.andExpect(jsonPath("$.code").value("SIGNUP_IP_LIMIT"));
	}

	// --- 2026-11-11 점검 ⑤ 로그인 보호 ---

	@Test
	void someoneElseFailingCannotLockTheOwnerOut() throws Exception {
		// 잠금은 아이디+접속 주소별이다. 다른 곳에서 5번 틀려도 주인은 자기 주소에서 그대로 로그인한다.
		String loginId = uniqueLoginId();
		signedUpClient(loginId);
		ApiClient attacker = newClient().fromAddress(testAddress()).primeCsrf();
		for (int i = 0; i < LoginAttemptLimiter.MAX_FAILURES; i++) {
			attacker.post("/api/auth/login", login(loginId, "wrong-password")).andExpect(status().isUnauthorized());
		}
		attacker.post("/api/auth/login", login(loginId, PASSWORD))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("LOGIN_LOCKED"));
		newClient().fromAddress(testAddress()).primeCsrf().post("/api/auth/login", login(loginId, PASSWORD)).andExpect(status().isOk());
	}

	@Test
	void oneAddressFailingAcrossManyIdsIsSlowedDown() throws Exception {
		String loginId = uniqueLoginId();
		signedUpClient(loginId);
		ApiClient sprayer = newClient().fromAddress(testAddress()).primeCsrf();
		for (int i = 0; i < AccountService.ADDRESS_LOGIN.maxFailures(); i++) {
			sprayer.post("/api/auth/login", login(uniqueLoginId(), "123456789")).andExpect(status().isUnauthorized());
		}
		// 맞는 비밀번호라도 그 주소에서는 15분 동안 막힌다.
		sprayer.post("/api/auth/login", login(loginId, PASSWORD))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("LOGIN_LOCKED"));
	}

	@Test
	void signupAttemptsPerAddressAreCountedBeforeTheTakenIdAnswer() throws Exception {
		String taken = uniqueLoginId();
		signedUpClient(taken);
		ApiClient prober = newClient().fromAddress(testAddress()).primeCsrf();
		for (int i = 0; i < AccountService.ADDRESS_SIGNUP.maxFailures(); i++) {
			prober.post("/api/auth/signup", signup(taken, PASSWORD, "확인")).andExpect(jsonPath("$.code").value("LOGIN_ID_TAKEN"));
		}
		prober.post("/api/auth/signup", signup(taken, PASSWORD, "확인"))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("SIGNUP_TOO_MANY"));
	}

	@Test
	void currentPasswordChecksLockAfterRepeatedFailures() throws Exception {
		ApiClient client = signedUpClient(uniqueLoginId());
		for (int i = 0; i < LoginAttemptLimiter.MAX_FAILURES; i++) {
			client.delete("/api/me", "{\"password\":\"wrong-password\"}").andExpect(jsonPath("$.code").value("WRONG_PASSWORD"));
		}
		client.post("/api/me/password", passwordChange(PASSWORD, "new-password-1"))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("PASSWORD_LOCKED"));
		client.get("/api/me").andExpect(status().isOk());
	}

	@Test
	void passwordChangeGivesThisDeviceANewSessionId() throws Exception {
		ApiClient client = signedUpClient(uniqueLoginId());
		Cookie before = client.cookie("SESSION");
		client.post("/api/me/password", passwordChange(PASSWORD, "new-password-1")).andExpect(status().isNoContent());
		Cookie after = client.cookie("SESSION");
		assertThat(after.getValue()).isNotEqualTo(before.getValue());
		client.get("/api/me").andExpect(status().isOk());
		// 예전 세션 쿠키를 가진 사람은 더 이상 쓸 수 없다.
		mvc.perform(get("/api/me").cookie(before)).andExpect(status().isUnauthorized());
	}

	/** 테스트마다 겹치지 않는 문서용 주소(203.0.113.0/24·192.0.2.0/24). 같은 JVM의 다른 테스트 기록과 섞이지 않게 한다. */
	private static String testAddress() {
		int n = ADDRESS_SEQ.incrementAndGet();
		return (n % 2 == 0 ? "203.0.113." : "192.0.2.") + (n / 2 % 254 + 1);
	}

	private static final java.util.concurrent.atomic.AtomicInteger ADDRESS_SEQ =
			new java.util.concurrent.atomic.AtomicInteger(java.util.concurrent.ThreadLocalRandom.current().nextInt(0, 400));

	private ApiClient signedUpClient(String loginId) throws Exception {
		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/signup", signup(loginId, PASSWORD, "닉")).andExpect(status().isCreated());
		return client;
	}

	private long userId(String loginId) {
		return jdbc.sql("SELECT id FROM users WHERE login_id = :loginId").param("loginId", loginId).query(Long.class).single();
	}

	private int userCount() {
		return jdbc.sql("SELECT count(*) FROM users").query(Integer.class).single();
	}

	private static String signup(String loginId, String password, String nickname) {
		return "{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\",\"nickname\":\"" + nickname + "\"}";
	}

	private static String login(String loginId, String password) {
		return "{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\"}";
	}

	private static String passwordChange(String current, String next) {
		return "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}";
	}
}
