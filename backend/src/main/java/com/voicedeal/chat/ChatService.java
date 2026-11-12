package com.voicedeal.chat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.admin.AdminAccess;
import com.voicedeal.common.ApiException;

/**
 * 게임 화면 채팅. 채널은 게임 주소 이름이고 방이 있는 게임은 방 번호를 붙인다(seven-poker/12).
 * 한 사람은 1초에 한 번까지 보내고, 한 메시지는 200자까지다. 관리자는 메시지를 지울 수 있다.
 * 채팅은 하루만 남긴다(2026-11-03 사용자 결정 "채팅은 하루만 남기자"). 하루 지난 메시지는 화면에서 빠지고
 * {@link ChatCleanup}이 한 시간마다 지운다(관리자가 지운 메시지 포함).
 */
@Service
@Profile("!skeleton")
public class ChatService {

	static final int MAX_LENGTH = 200;
	static final int RECENT = 50;
	/** 채팅을 남기는 기간. 화면 읽기와 정리 작업이 같이 쓴다. */
	static final String KEEP = "1 day";
	static final Set<String> GAMES = Set.of("baccarat", "blackjack", "seven-poker", "slot", "roulette", "sic-bo",
			"video-poker", "dragon-tiger", "raccoon-hunt", "ultimate-holdem", "holdem", "hilo", "crash", "raccoon-race", "baccarat-squeeze", "dragon-tiger-squeeze");
	static final Set<String> ROOM_GAMES = Set.of("seven-poker", "holdem", "hilo");
	private static final Pattern CHANNEL = Pattern.compile("^([a-z]+(?:-[a-z]+)*)(?:/([1-9][0-9]{0,14}))?$");
	// 줄바꿈·탭 등 제어 문자는 공백으로, 연속 공백은 하나로 줄인다.
	private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}\\u2028\\u2029]+");

	public record Message(long id, String nickname, String body, OffsetDateTime createdAt, boolean mine, boolean admin, String nameFrame, String nameColor) {
	}

	public record Page(String channel, List<Message> messages, boolean canModerate) {
	}

	public record SendRequest(String channel, String body) {
	}

	private final JdbcClient jdbc;
	private final AdminAccess admins;
	private final ChatNotifier notifier;

	public ChatService(JdbcClient jdbc, AdminAccess admins, ChatNotifier notifier) {
		this.jdbc = jdbc;
		this.admins = admins;
		this.notifier = notifier;
	}

	/** 채널 이름이 맞는지. 맞지 않으면 null. */
	static String channel(String raw) {
		if (raw == null) {
			return null;
		}
		var m = CHANNEL.matcher(raw);
		if (!m.matches() || !GAMES.contains(m.group(1)) || (m.group(2) != null && !ROOM_GAMES.contains(m.group(1)))) {
			return null;
		}
		return raw;
	}

	private static String requireChannel(String raw) {
		String channel = channel(raw);
		if (channel == null) {
			throw ApiException.badRequest("INVALID_CHANNEL", "채팅방을 찾을 수 없습니다.");
		}
		return channel;
	}

	/**
	 * 방이 있는 게임의 방 채팅(seven-poker/12)은 그 방에 지금 앉아 있는 사람만 읽고 쓴다(관리자는 지우기 위해 예외).
	 * 예전에는 형식만 보아 방 번호를 바꿔 가며 남의 방 채팅(친구 초대 방 포함)을 읽고 쓸 수 있었다(2026-11-11 점검 ⑦).
	 */
	private void requireRoomAccess(long userId, String channel) {
		requireRoomAccess(userId, channel, admins.isAdmin(userId));
	}

	private void requireRoomAccess(long userId, String channel, boolean admin) {
		int slash = channel.indexOf('/');
		if (slash < 0 || admin) {
			return;
		}
		String gameType = switch (channel.substring(0, slash)) {
		case "seven-poker" -> "SEVEN_POKER";
		case "holdem" -> "HOLDEM";
		default -> "HILO";
		};
		boolean seated = jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM game_sessions s JOIN session_players sp ON sp.session_id = s.id
				               WHERE s.id = :room AND s.game_type = :type AND s.status = 'OPEN'
				                 AND sp.user_id = :userId AND sp.left_at IS NULL)
				""")
				.param("room", Long.parseLong(channel.substring(slash + 1)))
				.param("type", gameType)
				.param("userId", userId)
				.query(Boolean.class)
				.single();
		if (!seated) {
			throw new ApiException(HttpStatus.FORBIDDEN, "CHAT_ROOM_ONLY", "이 방에 앉은 사람만 방 채팅을 볼 수 있어요.");
		}
	}

	/** 메시지 본문을 다듬는다(제어 문자 제거, 앞뒤·연속 공백 정리). */
	static String clean(String body) {
		if (body == null) {
			return "";
		}
		return CONTROL.matcher(body).replaceAll(" ").replaceAll(" {2,}", " ").strip();
	}

	/** 채널의 메시지(오래된 것부터). after가 있으면 그보다 새 것만, 없으면 최근 50개. */
	@Transactional(readOnly = true)
	public Page read(long userId, String rawChannel, Long after) {
		String channel = requireChannel(rawChannel);
		// 관리자 여부는 한 번만 묻는다(예전에는 방 확인과 응답에서 두 번 조회했다).
		boolean admin = admins.isAdmin(userId);
		requireRoomAccess(userId, channel, admin);
		List<Message> messages = jdbc.sql("""
				SELECT * FROM (
				  SELECT m.id, u.nickname, m.body, m.created_at, m.user_id = :userId AS mine, u.role = 'ADMIN' AS admin, u.name_frame, u.name_color
				  FROM chat_messages m JOIN users u ON u.id = m.user_id
				  WHERE m.channel = :channel AND m.deleted_at IS NULL AND m.id > :after
				    AND m.created_at > now() - CAST(:keep AS interval)
				  ORDER BY m.id DESC LIMIT :limit) recent
				ORDER BY id
				""")
				.param("userId", userId)
				.param("channel", channel)
				.param("after", after == null ? 0L : after)
				.param("limit", RECENT)
				.param("keep", KEEP)
				.query((rs, n) -> new Message(rs.getLong("id"), rs.getString("nickname"), rs.getString("body"),
						rs.getObject("created_at", OffsetDateTime.class), rs.getBoolean("mine"), rs.getBoolean("admin"), rs.getString("name_frame"), rs.getString("name_color")))
				.list();
		return new Page(channel, messages, admin);
	}

	@Transactional
	public Message send(long userId, SendRequest request) {
		String channel = requireChannel(request == null ? null : request.channel());
		String body = clean(request.body());
		if (body.isEmpty()) {
			throw ApiException.badRequest("EMPTY_MESSAGE", "보낼 말을 적어 주세요.");
		}
		if (body.codePointCount(0, body.length()) > MAX_LENGTH) {
			throw ApiException.badRequest("MESSAGE_TOO_LONG", "채팅은 200자까지 보낼 수 있어요.");
		}
		// 같은 사람의 요청을 한 줄씩 처리해 1초 제한을 확실히 지킨다.
		jdbc.sql("SELECT id FROM users WHERE id = :id AND status = 'ACTIVE' FOR UPDATE").param("id", userId)
				.query(Long.class).optional()
				.orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "CHAT_NOT_ALLOWED", "채팅을 보낼 수 없는 계정이에요."));
		boolean tooFast = jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM chat_messages WHERE user_id = :id AND created_at > now() - interval '1 second')
				""").param("id", userId).query(Boolean.class).single();
		if (tooFast) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "CHAT_TOO_FAST", "조금 천천히 보내 주세요.");
		}
		requireRoomAccess(userId, channel);
		Message message = jdbc.sql("""
				WITH m AS (INSERT INTO chat_messages (channel, user_id, body) VALUES (:channel, :userId, :body)
				           RETURNING id, user_id, body, created_at)
				SELECT m.id, u.nickname, m.body, m.created_at, u.role = 'ADMIN' AS admin, u.name_frame, u.name_color FROM m JOIN users u ON u.id = m.user_id
				""")
				.param("channel", channel)
				.param("userId", userId)
				.param("body", body)
				.query((rs, n) -> new Message(rs.getLong("id"), rs.getString("nickname"), rs.getString("body"),
						rs.getObject("created_at", OffsetDateTime.class), true, rs.getBoolean("admin"), rs.getString("name_frame"), rs.getString("name_color")))
				.single();
		notifier.changed(channel);
		return message;
	}

	/** 관리자만 지운다. 지운 메시지는 바로 화면에서 빠지고, 기록은 하루 동안 남았다가 정리 작업이 지운다. */
	@Transactional
	public void delete(long adminId, long messageId) {
		admins.require(adminId);
		String channel = jdbc.sql("""
				UPDATE chat_messages SET deleted_at = now(), deleted_by = :adminId
				WHERE id = :id AND deleted_at IS NULL RETURNING channel
				""")
				.param("adminId", adminId)
				.param("id", messageId)
				.query(String.class)
				.optional()
				.orElseThrow(() -> ApiException.notFound("MESSAGE_NOT_FOUND", "메시지를 찾을 수 없습니다."));
		notifier.changed(channel);
	}

	/** 남기는 기간이 지난 채팅을 지우고 지운 개수를 돌려준다. 화면은 이미 하루 지난 것을 보이지 않으므로 알림은 보내지 않는다. */
	@Transactional
	public int purge() {
		return jdbc.sql("DELETE FROM chat_messages WHERE created_at <= now() - CAST(:keep AS interval)")
				.param("keep", KEEP)
				.update();
	}
}
