package com.voicedeal.friend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

/** 친구 요청·수락·거절·삭제, 찾기, 접속 중·지금 앉은 방, 게임 초대 수락 시 방 만들기를 실제 DB에서 확인한다. */
class FriendApiTest extends PostgresIntegrationTest {

	record Member(long id, String nickname, ApiClient client) {
	}

	Member member(String prefix) throws Exception {
		String login = uniqueLoginId();
		String nickname = prefix + login.substring(1, 7);
		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/signup", "{\"loginId\":\"" + login + "\",\"password\":\"correct-horse\",\"nickname\":\"" + nickname + "\"}")
				.andExpect(status().isCreated());
		long id = jdbc.sql("SELECT id FROM users WHERE login_id = :login").param("login", login).query(Long.class).single();
		return new Member(id, nickname, client);
	}

	void befriend(Member a, Member b) throws Exception {
		a.client.post("/api/friends/" + b.id + "/request", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.relation").value("OUTGOING"));
		b.client.post("/api/friends/" + a.id + "/accept", "{}").andExpect(status().isNoContent());
	}

	@Test
	void requestAcceptDeclineAndRemoveKeepOneRowPerPair() throws Exception {
		Member a = member("친구가");
		Member b = member("친구나");
		Member c = member("친구다");

		a.client.get("/api/friends/search?nickname=" + b.nickname.substring(0, 5)).andExpect(status().isOk())
				.andExpect(jsonPath("$[0].userId").value(b.id)).andExpect(jsonPath("$[0].relation").value("NONE"));
		a.client.post("/api/friends/" + a.id + "/request", "{}").andExpect(status().isBadRequest());
		a.client.post("/api/friends/" + b.id + "/request", "{}").andExpect(jsonPath("$.relation").value("OUTGOING"));
		a.client.post("/api/friends/" + b.id + "/request", "{}").andExpect(jsonPath("$.relation").value("OUTGOING"));
		b.client.get("/api/friends/pulse").andExpect(jsonPath("$.incomingRequests").value(1));
		b.client.get("/api/friends").andExpect(jsonPath("$.incoming[0].userId").value(a.id));
		a.client.get("/api/friends/search?nickname=" + b.nickname).andExpect(jsonPath("$[0].relation").value("OUTGOING"));
		// 받은 쪽이 요청을 보내면 바로 친구가 된다.
		b.client.post("/api/friends/" + a.id + "/request", "{}").andExpect(jsonPath("$.relation").value("FRIEND"));
		a.client.get("/api/friends").andExpect(jsonPath("$.friends[0].userId").value(b.id)).andExpect(jsonPath("$.friends[0].online").value(true))
				.andExpect(jsonPath("$.friends[0].room").doesNotExist());
		assertThat(pairRows(a, b)).isEqualTo(1);

		c.client.post("/api/friends/" + a.id + "/request", "{}").andExpect(status().isOk());
		a.client.post("/api/friends/" + c.id + "/decline", "{}").andExpect(status().isNoContent());
		a.client.post("/api/friends/" + c.id + "/decline", "{}").andExpect(status().isNotFound());
		assertThat(pairRows(a, c)).isZero();
		// 다른 사람이 보낸 요청을 남이 대신 받을 수 없다.
		c.client.post("/api/friends/" + a.id + "/request", "{}").andExpect(status().isOk());
		b.client.post("/api/friends/" + c.id + "/accept", "{}").andExpect(status().isNotFound());
		c.client.post("/api/friends/" + a.id + "/remove", "{}").andExpect(status().isNoContent());

		a.client.post("/api/friends/" + b.id + "/remove", "{}").andExpect(status().isNoContent());
		a.client.get("/api/friends").andExpect(jsonPath("$.friends").isEmpty());
		newClient().get("/api/friends").andExpect(status().isUnauthorized());
	}

	@Test
	void acceptedInviteCreatesARoomHostedByTheSenderWithBothSeated() throws Exception {
		Member a = member("초대가");
		Member b = member("초대나");
		Member stranger = member("초대다");
		befriend(a, b);

		stranger.client.post("/api/friends/" + a.id + "/invite", "{\"game\":\"HOLDEM\"}").andExpect(status().isConflict());
		a.client.post("/api/friends/" + b.id + "/invite", "{\"game\":\"BLACKJACK\"}").andExpect(status().isBadRequest());
		a.client.post("/api/friends/" + b.id + "/invite", "{\"game\":\"SEVEN_POKER\"}").andExpect(status().isOk());
		String body = a.client.post("/api/friends/" + b.id + "/invite", "{\"game\":\"HOLDEM\"}").andExpect(status().isOk())
				.andExpect(jsonPath("$.game").value("HOLDEM")).andReturn().getResponse().getContentAsString();
		long inviteId = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
		// 같은 친구에게 다시 보내면 기다리는 초대 하나의 게임만 바뀐다.
		assertThat(jdbc.sql("SELECT count(*) FROM game_invites WHERE from_user_id = :a AND status = 'PENDING'").param("a", a.id)
				.query(Long.class).single()).isEqualTo(1);
		b.client.get("/api/friends/pulse").andExpect(jsonPath("$.invitesIn[0].id").value(inviteId))
				.andExpect(jsonPath("$.invitesIn[0].from.userId").value(a.id));

		stranger.client.post("/api/friends/invites/" + inviteId + "/accept", "{}").andExpect(status().isNotFound());
		String started = b.client.post("/api/friends/invites/" + inviteId + "/accept", "{}").andExpect(status().isOk())
				.andExpect(jsonPath("$.game").value("HOLDEM")).andReturn().getResponse().getContentAsString();
		long roomId = Long.parseLong(started.replaceAll(".*\"roomId\":(\\d+).*", "$1"));
		// 다시 눌러도 같은 방이다.
		b.client.post("/api/friends/invites/" + inviteId + "/accept", "{}").andExpect(jsonPath("$.roomId").value(roomId));

		assertThat(jdbc.sql("SELECT host_user_id FROM holdem_rooms WHERE session_id = :r").param("r", roomId).query(Long.class).single())
				.isEqualTo(a.id);
		assertThat(jdbc.sql("SELECT user_id FROM session_players WHERE session_id = :r AND left_at IS NULL ORDER BY seat_no")
				.param("r", roomId).query(Long.class).list()).containsExactly(a.id, b.id);
		a.client.get("/api/friends/pulse").andExpect(jsonPath("$.started[0].roomId").value(roomId))
				.andExpect(jsonPath("$.started[0].game").value("HOLDEM"));
		a.client.get("/api/friends").andExpect(jsonPath("$.friends[0].room.roomId").value(roomId))
				.andExpect(jsonPath("$.friends[0].room.game").value("HOLDEM"));
	}

	@Test
	void inviteFailsWholeWhenTheSenderCannotSitAndExpiredOrClosedInvitesCannotStart() throws Exception {
		Member a = member("실패가");
		Member b = member("실패나");
		befriend(a, b);
		jdbc.sql("UPDATE users SET chip_balance = 500 WHERE id = :id").param("id", a.id).update();
		long invite = inviteId(a, b, "SEVEN_POKER");
		b.client.post("/api/friends/invites/" + invite + "/accept", "{}").andExpect(status().is4xxClientError())
				.andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith("초대한 친구가 지금 방을 만들 수 없어요")));
		assertThat(jdbc.sql("SELECT status FROM game_invites WHERE id = :id").param("id", invite).query(String.class).single()).isEqualTo("PENDING");
		assertThat(jdbc.sql("SELECT count(*) FROM session_players WHERE user_id IN (:a, :b) AND left_at IS NULL")
				.param("a", a.id).param("b", b.id).query(Long.class).single()).isZero();

		jdbc.sql("UPDATE game_invites SET expires_at = now() - interval '1 second' WHERE id = :id").param("id", invite).update();
		b.client.post("/api/friends/invites/" + invite + "/accept", "{}").andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVITE_EXPIRED"));
		b.client.get("/api/friends/pulse").andExpect(jsonPath("$.invitesIn").isEmpty());

		long declined = inviteId(a, b, "HILO");
		b.client.post("/api/friends/invites/" + declined + "/decline", "{}").andExpect(status().isNoContent());
		b.client.post("/api/friends/invites/" + declined + "/accept", "{}").andExpect(status().isConflict());
		long cancelled = inviteId(a, b, "HILO");
		b.client.post("/api/friends/invites/" + cancelled + "/cancel", "{}").andExpect(status().isNotFound());
		a.client.post("/api/friends/invites/" + cancelled + "/cancel", "{}").andExpect(status().isNoContent());
		// 친구를 지우면 기다리던 초대도 닫힌다.
		long open = inviteId(a, b, "HILO");
		b.client.post("/api/friends/" + a.id + "/remove", "{}").andExpect(status().isNoContent());
		assertThat(jdbc.sql("SELECT status FROM game_invites WHERE id = :id").param("id", open).query(String.class).single()).isEqualTo("CANCELLED");
	}

	@Test
	void invitesFromSuspendedOrWithdrawnMembersCannotStartARoom() throws Exception {
		// 2026-11-11 점검 ⑥: 초대한 사람이 정지·탈퇴했으면 받은 초대가 보이지 않고, 수락해도 방이 만들어지지 않는다.
		Member a = member("정지가");
		Member b = member("정지나");
		befriend(a, b);
		long invite = inviteId(a, b, "HOLDEM");
		jdbc.sql("UPDATE users SET status = 'SUSPENDED', suspended_at = now() WHERE id = :id").param("id", a.id).update();
		b.client.get("/api/friends/pulse").andExpect(jsonPath("$.invitesIn").isEmpty());
		b.client.post("/api/friends/invites/" + invite + "/accept", "{}").andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVITE_CLOSED"));
		assertThat(jdbc.sql("SELECT count(*) FROM session_players WHERE user_id IN (:a, :b) AND left_at IS NULL")
				.param("a", a.id).param("b", b.id).query(Long.class).single()).isZero();

		// 스스로 탈퇴하면 보냈거나 받은 기다리는 초대가 모두 취소된다.
		Member c = member("탈퇴가");
		befriend(b, c);
		long sent = inviteId(c, b, "HILO");
		long received = inviteId(b, c, "SEVEN_POKER");
		c.client.delete("/api/me", "{\"password\":\"correct-horse\"}").andExpect(status().isNoContent());
		assertThat(jdbc.sql("SELECT status FROM game_invites WHERE id IN (:a, :b) ORDER BY id").param("a", sent).param("b", received)
				.query(String.class).list()).containsExactly("CANCELLED", "CANCELLED");
	}

	long inviteId(Member from, Member to, String game) throws Exception {
		String body = from.client.post("/api/friends/" + to.id + "/invite", "{\"game\":\"" + game + "\"}").andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
	}

	long pairRows(Member a, Member b) {
		return jdbc.sql("SELECT count(*) FROM friendships WHERE user_low = LEAST(:a, :b) AND user_high = GREATEST(:a, :b)")
				.param("a", a.id).param("b", b.id).query(Long.class).single();
	}
}
