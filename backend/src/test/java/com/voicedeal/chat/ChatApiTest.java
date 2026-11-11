package com.voicedeal.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.voicedeal.sevenpoker.SevenPokerService;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

/** 게임 채팅의 채널 검사·보내기·1초 제한·200자 제한·관리자 삭제·하루 보관을 실제 DB에서 확인한다. */
class ChatApiTest extends PostgresIntegrationTest {

	@Autowired
	ChatService chat;

	@Autowired
	SevenPokerService sevenPoker;

	record Player(long id, ApiClient client) {
	}

	@Test
	void playersChatPerGameChannelAndAdminsCanDeleteMessages() throws Exception {
		Player a = player("채팅너구리");
		Player b = player("채팅원숭이");
		a.client().post("/api/chat", "{\"channel\":\"baccarat\",\"body\":\"  안녕\\n하세요  \"}").andExpect(status().isOk())
				.andExpect(jsonPath("$.body").value("안녕 하세요")).andExpect(jsonPath("$.mine").value(true));
		// 1초 안에 또 보내면 막는다.
		a.client().post("/api/chat", "{\"channel\":\"baccarat\",\"body\":\"또\"}").andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("CHAT_TOO_FAST"));
		String room = "seven-poker/" + sevenPokerRoom(b);
		b.client().post("/api/chat", "{\"channel\":\"" + room + "\",\"body\":\"방 채팅\"}").andExpect(status().isOk());
		b.client().post("/api/chat", "{\"channel\":\"baccarat/3\",\"body\":\"x\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_CHANNEL"));
		jdbc.sql("UPDATE chat_messages SET created_at = created_at - interval '2 seconds'").update();
		b.client().post("/api/chat", "{\"channel\":\"unknown\",\"body\":\"x\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_CHANNEL"));
		b.client().post("/api/chat", "{\"channel\":\"baccarat\",\"body\":\"   \"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("EMPTY_MESSAGE"));
		b.client().post("/api/chat", "{\"channel\":\"baccarat\",\"body\":\"" + "가".repeat(201) + "\"}")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MESSAGE_TOO_LONG"));
		b.client().post("/api/chat", "{\"channel\":\"baccarat\",\"body\":\"반가워요\"}").andExpect(status().isOk());

		b.client().get("/api/chat?channel=baccarat").andExpect(status().isOk())
				.andExpect(jsonPath("$.messages.length()").value(2))
				.andExpect(jsonPath("$.messages[0].nickname").value("채팅너구리")).andExpect(jsonPath("$.messages[0].mine").value(false))
				.andExpect(jsonPath("$.messages[1].body").value("반가워요")).andExpect(jsonPath("$.messages[1].mine").value(true))
				.andExpect(jsonPath("$.canModerate").value(false));
		b.client().get("/api/chat?channel=" + room).andExpect(jsonPath("$.messages.length()").value(1));

		long first = jdbc.sql("SELECT min(id) FROM chat_messages WHERE channel = 'baccarat'").query(Long.class).single();
		b.client().delete("/api/chat/" + first, null).andExpect(status().isForbidden());
		jdbc.sql("UPDATE users SET role = 'ADMIN' WHERE id = :id").param("id", a.id()).update();
		a.client().get("/api/chat?channel=baccarat").andExpect(jsonPath("$.canModerate").value(true));
		a.client().delete("/api/chat/" + first, null).andExpect(status().isNoContent());
		b.client().get("/api/chat?channel=baccarat").andExpect(jsonPath("$.messages.length()").value(1));
		assertThat(jdbc.sql("SELECT deleted_by FROM chat_messages WHERE id = :id").param("id", first).query(Long.class).single())
				.isEqualTo(a.id());
	}

	@Test
	void roomChatIsOnlyForPeopleSeatedInThatRoom() throws Exception {
		// 2026-11-11 점검 ⑦: 방 번호를 바꿔 가며 남의 방 채팅을 읽거나 쓸 수 없다. 관리자는 지우기 위해 볼 수 있다.
		Player host = player("방장너구리");
		Player stranger = player("구경원숭이");
		Player admin = player("관리너구리");
		long roomId = sevenPokerRoom(host);
		String room = "seven-poker/" + roomId;
		host.client().post("/api/chat", "{\"channel\":\"" + room + "\",\"body\":\"우리끼리\"}").andExpect(status().isOk());

		stranger.client().get("/api/chat?channel=" + room).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("CHAT_ROOM_ONLY"));
		stranger.client().post("/api/chat", "{\"channel\":\"" + room + "\",\"body\":\"끼어들기\"}").andExpect(status().isForbidden());
		// 번호가 같아도 다른 게임의 방 채팅은 아니다.
		host.client().get("/api/chat?channel=holdem/" + roomId).andExpect(status().isForbidden());
		jdbc.sql("UPDATE users SET role = 'ADMIN' WHERE id = :id").param("id", admin.id()).update();
		admin.client().get("/api/chat?channel=" + room).andExpect(status().isOk()).andExpect(jsonPath("$.messages.length()").value(1));

		// 방에서 일어나면 더 이상 볼 수 없다.
		sevenPoker.leave(host.id(), roomId, new SevenPokerService.RoomRequest(UUID.randomUUID()));
		host.client().get("/api/chat?channel=" + room).andExpect(status().isForbidden());
	}

	@Test
	void chatIsKeptForOneDayThenPurged() throws Exception {
		Player a = player("하루너구리");
		a.client().post("/api/chat", "{\"channel\":\"crash\",\"body\":\"어제 말\"}").andExpect(status().isOk());
		jdbc.sql("UPDATE chat_messages SET created_at = created_at - interval '1 day 1 minute' WHERE user_id = :id")
				.param("id", a.id()).update();
		a.client().post("/api/chat", "{\"channel\":\"crash\",\"body\":\"지운 말\"}").andExpect(status().isOk());
		jdbc.sql("UPDATE chat_messages SET created_at = created_at - interval '1 day 1 minute', deleted_at = now(), deleted_by = :id"
				+ " WHERE body = '지운 말' AND user_id = :id").param("id", a.id()).update();
		a.client().post("/api/chat", "{\"channel\":\"crash\",\"body\":\"오늘 말\"}").andExpect(status().isOk());
		jdbc.sql("UPDATE chat_messages SET created_at = created_at - interval '23 hours' WHERE body = '오늘 말' AND user_id = :id")
				.param("id", a.id()).update();

		// 정리 전에도 하루 지난 말은 화면에 보이지 않는다.
		a.client().get("/api/chat?channel=crash").andExpect(jsonPath("$.messages.length()").value(1))
				.andExpect(jsonPath("$.messages[0].body").value("오늘 말"));
		assertThat(chat.purge()).isGreaterThanOrEqualTo(2);
		assertThat(jdbc.sql("SELECT body FROM chat_messages WHERE user_id = :id").param("id", a.id()).query(String.class).list())
				.containsExactly("오늘 말");
		assertThat(chat.purge()).isZero();
	}

	@Test
	void socketAddressIsNotTakenByTheDeleteAddress() throws Exception {
		Player a = player("소켓너구리");
		// 업그레이드 없는 요청에 WebSocket 처리기는 400을 준다. 삭제 주소가 가로채면 405가 된다.
		a.client().get("/api/chat/ws?channel=crash").andExpect(status().isBadRequest());
	}

	@Test
	void channelNamesFollowTheGameRoutes() {
		assertThat(ChatService.channel("crash")).isEqualTo("crash");
		assertThat(ChatService.channel("hilo/5")).isEqualTo("hilo/5");
		assertThat(ChatService.channel("hilo/0")).isNull();
		assertThat(ChatService.channel("crash/1")).isNull();
		assertThat(ChatService.channel("Crash")).isNull();
		assertThat(ChatService.channel(null)).isNull();
		assertThat(ChatService.clean(" a\t\tb \u0000 c ")).isEqualTo("a b c");
	}

	/** 이 사람이 방장으로 앉은 세븐 포커 방 번호. */
	private long sevenPokerRoom(Player host) {
		return sevenPoker.createRoom(host.id(), new SevenPokerService.CreateRoomRequest(UUID.randomUUID(), "채팅방")).roomId();
	}

	private Player player(String nickname) throws Exception {
		String login = uniqueLoginId();
		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/signup", "{\"loginId\":\"" + login + "\",\"password\":\"correct-horse\",\"nickname\":\"" + nickname + "\"}")
				.andExpect(status().isCreated());
		long id = jdbc.sql("SELECT id FROM users WHERE login_id = :login").param("login", login).query(Long.class).single();
		return new Player(id, client);
	}
}
