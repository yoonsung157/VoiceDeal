package com.voicedeal.sevenpoker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.voicedeal.common.ApiException;
import com.voicedeal.common.DevHeaderAuthenticationFilter;
import com.voicedeal.sevenpoker.SevenPokerService.ChoiceRequest;
import com.voicedeal.sevenpoker.SevenPokerService.CreateRoomRequest;
import com.voicedeal.sevenpoker.SevenPokerService.RoomRequest;
import com.voicedeal.user.UserService;

/**
 * 실제 서버 포트에 WebSocket으로 붙어 세븐 포커 알림을 검증한다(voicedeal_test의 임시 스키마, dev 헤더 로그인).
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("dev")
class SevenPokerSocketIntegrationTest {

	private static final String SCHEMA = "vd_7pws_" + UUID.randomUUID().toString().replace("-", "");
	private static final long QUIET_MS = 700;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		String url = System.getenv("TEST_DB_URL");
		registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
		registry.add("spring.datasource.username", () -> System.getenv("TEST_DB_USER"));
		registry.add("spring.datasource.password", () -> System.getenv("TEST_DB_PASSWORD"));
		registry.add("spring.flyway.schemas", () -> SCHEMA);
		registry.add("voicedeal.seven-poker.scheduler", () -> "false");
	}

	@AfterAll
	static void dropSchema() throws SQLException {
		try (Connection admin = DriverManager.getConnection(System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USER"),
				System.getenv("TEST_DB_PASSWORD")); Statement statement = admin.createStatement()) {
			statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		}
	}

	/** 받은 글을 줄 세워 두는 연결. */
	static final class Inbox extends TextWebSocketHandler {

		final BlockingQueue<String> messages = new LinkedBlockingQueue<>();

		@Override
		protected void handleTextMessage(WebSocketSession session, TextMessage message) {
			messages.add(message.getPayload());
		}

		String next() throws InterruptedException {
			String message = messages.poll(5, TimeUnit.SECONDS);
			assertThat(message).as("알림이 와야 합니다").isNotNull();
			return message;
		}

		void assertQuiet() throws InterruptedException {
			assertThat(messages.poll(QUIET_MS, TimeUnit.MILLISECONDS)).isNull();
		}
	}

	@LocalServerPort
	int port;

	@Autowired
	UserService users;

	@Autowired
	SevenPokerService poker;

	@Test
	void notifiesRoomAndLobbyAfterCommitOnly() throws Exception {
		long host = users.create("방장").userId();
		long guest = users.create("손님").userId();
		long other = users.create("옆방").userId();
		long roomId = poker.createRoom(host, new CreateRoomRequest(UUID.randomUUID(), "알림방")).roomId();
		long otherRoomId = poker.createRoom(other, new CreateRoomRequest(UUID.randomUUID(), "옆방")).roomId();

		Inbox room = new Inbox();
		Inbox lobby = new Inbox();
		Inbox otherRoom = new Inbox();
		WebSocketSession roomSession = connect(host, "?roomId=" + roomId, room);
		WebSocketSession lobbySession = connect(guest, "", lobby);
		WebSocketSession otherSession = connect(other, "?roomId=" + otherRoomId, otherRoom);
		try {
			poker.join(guest, roomId, new RoomRequest(UUID.randomUUID()));
			assertThat(room.next()).isEqualTo("{\"type\":\"room-changed\",\"roomId\":" + roomId + "}");
			assertThat(lobby.next()).isEqualTo("{\"type\":\"rooms-changed\"}");
			otherRoom.assertQuiet();

			// 방장이 아닌 사람의 시작은 거절되어 롤백되므로 알림이 없다.
			assertThatThrownBy(() -> poker.start(guest, roomId, new RoomRequest(UUID.randomUUID())))
					.isInstanceOf(ApiException.class);
			room.assertQuiet();

			// 판 시작은 한 트랜잭션에서 여러 번 바뀌어도 알림은 한 번이다.
			long roundId = poker.start(host, roomId, new RoomRequest(UUID.randomUUID())).hand().roundId();
			room.next();
			room.assertQuiet();
			// 판 시작은 로비에 보이는 값(진행 중)이 바뀌므로 로비에도 간다.
			assertThat(lobby.next()).isEqualTo("{\"type\":\"rooms-changed\"}");

			// 초이스처럼 방 안만 바뀌면 그 방에만 보내고 로비에는 보내지 않는다(백엔드 점검 2-3).
			poker.choose(host, roundId, new ChoiceRequest(UUID.randomUUID(), 0, 1));
			assertThat(room.next()).isEqualTo("{\"type\":\"room-changed\",\"roomId\":" + roomId + "}");
			lobby.assertQuiet();
		} finally {
			roomSession.close();
			lobbySession.close();
			otherSession.close();
		}
	}

	@Test
	void rejectsAnonymousConnection() {
		StandardWebSocketClient client = new StandardWebSocketClient();
		assertThatThrownBy(() -> client
				.execute(new Inbox(), new WebSocketHttpHeaders(), URI.create(url("")))
				.get(5, TimeUnit.SECONDS))
				.hasStackTraceContaining("401");
	}

	/** 운영처럼 Caddy가 HTTPS를 풀고 http로 넘겨도 브라우저의 https 출처를 같은 출처로 본다(예전엔 403). */
	@Test
	void acceptsHttpsOriginBehindProxy() throws Exception {
		long userId = users.create("프록시").userId();
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		headers.add("Origin", "https://127.0.0.1");
		headers.add("X-Forwarded-Proto", "https");
		WebSocketSession session = connect(userId, "", new Inbox(), headers);
		session.close();
	}

	private WebSocketSession connect(long userId, String query, Inbox inbox) throws Exception {
		return connect(userId, query, inbox, new WebSocketHttpHeaders());
	}

	private WebSocketSession connect(long userId, String query, Inbox inbox, WebSocketHttpHeaders headers) throws Exception {
		headers.add(DevHeaderAuthenticationFilter.HEADER, Long.toString(userId));
		return new StandardWebSocketClient().execute(inbox, headers, URI.create(url(query))).get(5, TimeUnit.SECONDS);
	}

	private String url(String query) {
		return "ws://127.0.0.1:" + port + SevenPokerSocketConfig.PATH + query;
	}
}
