package com.voicedeal.friend;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.voicedeal.common.ApiException;
import com.voicedeal.hilo.HiLoService;
import com.voicedeal.holdem.HoldemService;
import com.voicedeal.sevenpoker.SevenPokerService;

/**
 * 친구(2026-11-05 사용자 지시): 닉네임으로 찾아 요청·수락·거절, 목록·삭제, 접속 중과 지금 앉은 멀티 방,
 * 그리고 친구에게 멀티 게임 같이 하기 초대(받으면 보낸 사람이 방장인 방을 만들어 둘을 앉힌다).
 * 친구 관계는 두 사람 사이에 한 줄이고 거절·취소·삭제는 줄을 지운다. 칩은 움직이지 않으므로 요청 ID 없이 상태로만 거듭 보내도 안전하게 한다.
 */
@Service
@Profile("!skeleton")
public class FriendService {

	static final int MAX_RELATIONS = 100;
	static final int SEARCH_LIMIT = 10;
	static final String ONLINE_WINDOW = "2 minutes";
	static final String INVITE_TTL = "3 minutes";
	static final Set<String> GAMES = Set.of("SEVEN_POKER", "HILO", "HOLDEM");

	public record Person(long userId, String nickname, String nameFrame, String nameColor) {
	}

	public record Room(String game, long roomId, String name) {
	}

	public record Friend(long userId, String nickname, String nameFrame, String nameColor, boolean online, Room room) {
	}

	public record Invite(long id, Person from, Person to, String game, String createdAt, String expiresAt) {
	}

	public record Overview(List<Friend> friends, List<Person> incoming, List<Person> outgoing, List<Invite> invitesIn,
			List<Invite> invitesOut) {
	}

	/** 화면이 15초마다 받는 요약: 받은 친구 요청 수, 기다리는 받은 초대, 방금 받아들여진 내가 보낸 초대(방으로 데려가기). */
	public record Pulse(int incomingRequests, List<Invite> invitesIn, List<Started> started) {
	}

	public record Started(long inviteId, String game, long roomId) {
	}

	/** relation: NONE·FRIEND·INCOMING(그 사람이 나에게 요청)·OUTGOING(내가 요청). */
	public record Found(long userId, String nickname, String nameFrame, String nameColor, String relation) {
	}

	private final JdbcClient jdbc;
	private final SevenPokerService sevenPoker;
	private final HiLoService hilo;
	private final HoldemService holdem;

	public FriendService(JdbcClient jdbc, SevenPokerService sevenPoker, HiLoService hilo, HoldemService holdem) {
		this.jdbc = jdbc;
		this.sevenPoker = sevenPoker;
		this.hilo = hilo;
		this.holdem = holdem;
	}

	/** 마지막 활동 시각을 남긴다. 너무 자주 쓰지 않게 30초 안에 남긴 적이 있으면 건너뛴다. */
	public void touch(long userId) {
		jdbc.sql("""
				UPDATE users SET last_seen_at = now()
				WHERE id = :id AND (last_seen_at IS NULL OR last_seen_at < now() - interval '30 seconds')
				""").param("id", userId).update();
	}

	public Pulse pulse(long userId) {
		touch(userId);
		int incoming = jdbc.sql("""
				SELECT count(*) FROM friendships f JOIN users u ON u.id = f.requester_id
				WHERE f.status = 'PENDING' AND f.requester_id <> :me AND :me IN (f.user_low, f.user_high) AND u.status = 'ACTIVE'
				""").param("me", userId).query(Integer.class).single();
		List<Started> started = jdbc.sql("""
				SELECT id, game_type, room_id FROM game_invites
				WHERE from_user_id = :me AND status = 'ACCEPTED' AND responded_at > now() - interval '1 minute'
				ORDER BY responded_at DESC
				""").param("me", userId)
				.query((rs, n) -> new Started(rs.getLong("id"), rs.getString("game_type"), rs.getLong("room_id"))).list();
		return new Pulse(incoming, invites(userId, true), started);
	}

	public Overview overview(long userId) {
		touch(userId);
		List<Friend> friends = jdbc.sql("""
				SELECT u.id, u.nickname, u.name_frame, u.name_color, u.last_seen_at > now() - CAST(:window AS interval) AS online,
				       seat.game_type, seat.room_id, seat.room_name
				FROM friendships f
				JOIN users u ON u.id = CASE WHEN f.user_low = :me THEN f.user_high ELSE f.user_low END
				LEFT JOIN LATERAL (
				    SELECT s.game_type, s.id AS room_id, coalesce(sp7.name, hl.name, he.name) AS room_name
				    FROM session_players sp JOIN game_sessions s ON s.id = sp.session_id
				    LEFT JOIN seven_poker_rooms sp7 ON sp7.session_id = s.id
				    LEFT JOIN hilo_rooms hl ON hl.session_id = s.id
				    LEFT JOIN holdem_rooms he ON he.session_id = s.id
				    WHERE sp.user_id = u.id AND sp.left_at IS NULL AND s.status = 'OPEN'
				      AND s.game_type IN ('SEVEN_POKER', 'HILO', 'HOLDEM')
				    ORDER BY s.id DESC LIMIT 1) seat ON true
				WHERE f.status = 'ACCEPTED' AND :me IN (f.user_low, f.user_high) AND u.status = 'ACTIVE'
				ORDER BY online DESC NULLS LAST, u.nickname
				""").param("me", userId).param("window", ONLINE_WINDOW)
				.query((rs, n) -> {
					String game = rs.getString("game_type");
					Room room = game == null ? null : new Room(game, rs.getLong("room_id"), rs.getString("room_name"));
					return new Friend(rs.getLong("id"), rs.getString("nickname"), rs.getString("name_frame"), rs.getString("name_color"), rs.getBoolean("online"), room);
				}).list();
		return new Overview(friends, pending(userId, false), pending(userId, true), invites(userId, true), invites(userId, false));
	}

	/** mine이면 내가 보낸 요청, 아니면 받은 요청. */
	private List<Person> pending(long userId, boolean mine) {
		return jdbc.sql("""
				SELECT u.id, u.nickname, u.name_frame, u.name_color FROM friendships f
				JOIN users u ON u.id = CASE WHEN f.user_low = :me THEN f.user_high ELSE f.user_low END
				WHERE f.status = 'PENDING' AND :me IN (f.user_low, f.user_high) AND (f.requester_id = :me) = :mine
				  AND u.status = 'ACTIVE'
				ORDER BY f.created_at DESC
				""").param("me", userId).param("mine", mine).query(FriendService::person).list();
	}

	/** incoming이면 내가 받은, 아니면 내가 보낸 기다리는 초대(시간이 지난 것은 뺀다). */
	private List<Invite> invites(long userId, boolean incoming) {
		return jdbc.sql("""
				SELECT i.id, i.game_type, i.created_at, i.expires_at,
				       f.id AS f_id, f.nickname AS f_nick, f.name_frame AS f_frame, f.name_color AS f_color, t.id AS t_id, t.nickname AS t_nick, t.name_frame AS t_frame, t.name_color AS t_color
				FROM game_invites i JOIN users f ON f.id = i.from_user_id JOIN users t ON t.id = i.to_user_id
				WHERE i.status = 'PENDING' AND i.expires_at > now() AND f.status = 'ACTIVE' AND t.status = 'ACTIVE'
				  AND (CASE WHEN :incoming THEN i.to_user_id ELSE i.from_user_id END) = :me
				ORDER BY i.created_at DESC
				""").param("me", userId).param("incoming", incoming)
				.query((rs, n) -> new Invite(rs.getLong("id"),
						new Person(rs.getLong("f_id"), rs.getString("f_nick"), rs.getString("f_frame"), rs.getString("f_color")),
						new Person(rs.getLong("t_id"), rs.getString("t_nick"), rs.getString("t_frame"), rs.getString("t_color")),
						rs.getString("game_type"), rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant().toString(),
						rs.getObject("expires_at", java.time.OffsetDateTime.class).toInstant().toString()))
				.list();
	}

	/** 닉네임 앞부분으로 찾는다(대소문자 무시, 나와 탈퇴·정지 회원 제외). */
	public List<Found> search(long userId, String query) {
		String q = query == null ? "" : query.strip();
		if (q.isEmpty() || q.length() > 30) throw ApiException.badRequest("INVALID_QUERY", "찾을 닉네임을 1~30자로 입력해 주세요.");
		String like = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
		return jdbc.sql("""
				SELECT u.id, u.nickname, u.name_frame, u.name_color,
				       CASE WHEN f.status = 'ACCEPTED' THEN 'FRIEND' WHEN f.status = 'PENDING' AND f.requester_id = :me THEN 'OUTGOING'
				            WHEN f.status = 'PENDING' THEN 'INCOMING' ELSE 'NONE' END AS relation
				FROM users u
				LEFT JOIN friendships f ON f.user_low = LEAST(u.id, :me) AND f.user_high = GREATEST(u.id, :me)
				WHERE u.id <> :me AND u.status = 'ACTIVE' AND lower(u.nickname) LIKE lower(:like)
				ORDER BY lower(u.nickname) = lower(:q) DESC, u.nickname LIMIT :limit
				""").param("me", userId).param("like", like).param("q", q).param("limit", SEARCH_LIMIT)
				.query((rs, n) -> new Found(rs.getLong("id"), rs.getString("nickname"), rs.getString("name_frame"), rs.getString("name_color"), rs.getString("relation")))
				.list();
	}

	/** 친구 요청. 상대가 이미 나에게 요청해 두었으면 바로 친구가 된다. 이미 친구거나 요청 중이면 그대로 둔다. */
	@Transactional
	public String request(long userId, long targetId) {
		if (userId == targetId) throw ApiException.badRequest("SELF_FRIEND", "나에게는 친구 요청을 보낼 수 없어요.");
		lockPair(userId, targetId);
		if (!active(targetId)) throw ApiException.notFound("USER_NOT_FOUND", "그 회원을 찾을 수 없어요.");
		var current = relation(userId, targetId);
		if (current != null) {
			if ("ACCEPTED".equals(current.status())) return "FRIEND";
			if (current.requesterId() == userId) return "OUTGOING";
			accept(userId, targetId);
			return "FRIEND";
		}
		if (relations(userId) >= MAX_RELATIONS) {
			throw ApiException.conflict("TOO_MANY_FRIENDS", "친구와 보낸·받은 요청을 합쳐 " + MAX_RELATIONS + "명까지만 둘 수 있어요.");
		}
		jdbc.sql("""
				INSERT INTO friendships (user_low, user_high, requester_id, status) VALUES (LEAST(:a, :b), GREATEST(:a, :b), :a, 'PENDING')
				""").param("a", userId).param("b", targetId).update();
		return "OUTGOING";
	}

	/** 받은 요청 수락. */
	@Transactional
	public void accept(long userId, long requesterId) {
		int done = jdbc.sql("""
				UPDATE friendships SET status = 'ACCEPTED', accepted_at = now()
				WHERE user_low = LEAST(:a, :b) AND user_high = GREATEST(:a, :b) AND status = 'PENDING' AND requester_id = :b
				""").param("a", userId).param("b", requesterId).update();
		if (done == 0) throw ApiException.notFound("REQUEST_NOT_FOUND", "받은 친구 요청이 없어요.");
	}

	/** 받은 요청 거절. */
	@Transactional
	public void decline(long userId, long requesterId) {
		int done = jdbc.sql("""
				DELETE FROM friendships
				WHERE user_low = LEAST(:a, :b) AND user_high = GREATEST(:a, :b) AND status = 'PENDING' AND requester_id = :b
				""").param("a", userId).param("b", requesterId).update();
		if (done == 0) throw ApiException.notFound("REQUEST_NOT_FOUND", "받은 친구 요청이 없어요.");
	}

	/** 친구 삭제 또는 내가 보낸 요청 취소. 서로 기다리던 게임 초대도 함께 취소한다. */
	@Transactional
	public void remove(long userId, long otherId) {
		int done = jdbc.sql("""
				DELETE FROM friendships
				WHERE user_low = LEAST(:a, :b) AND user_high = GREATEST(:a, :b) AND (status = 'ACCEPTED' OR requester_id = :a)
				""").param("a", userId).param("b", otherId).update();
		if (done == 0) throw ApiException.notFound("FRIEND_NOT_FOUND", "친구나 보낸 요청이 없어요.");
		jdbc.sql("""
				UPDATE game_invites SET status = 'CANCELLED', responded_at = now()
				WHERE status = 'PENDING' AND ((from_user_id = :a AND to_user_id = :b) OR (from_user_id = :b AND to_user_id = :a))
				""").param("a", userId).param("b", otherId).update();
	}

	/** 친구에게 게임 초대. 같은 친구에게 기다리는 초대가 있으면 게임을 바꾸고 시간을 새로 잰다. */
	@Transactional
	public Invite invite(long userId, long friendId, String game) {
		if (game == null || !GAMES.contains(game)) throw ApiException.badRequest("INVALID_GAME", "세븐 포커·하이로우·텍사스 홀덤 중에서 골라 주세요.");
		var current = relation(userId, friendId);
		if (current == null || !"ACCEPTED".equals(current.status())) throw ApiException.conflict("NOT_FRIENDS", "친구에게만 초대를 보낼 수 있어요.");
		if (!active(friendId)) throw ApiException.notFound("USER_NOT_FOUND", "그 회원을 찾을 수 없어요.");
		long id = jdbc.sql("""
				INSERT INTO game_invites (from_user_id, to_user_id, game_type, expires_at)
				VALUES (:me, :to, :game, now() + CAST(:ttl AS interval))
				ON CONFLICT (from_user_id, to_user_id) WHERE status = 'PENDING'
				DO UPDATE SET game_type = EXCLUDED.game_type, created_at = now(), expires_at = EXCLUDED.expires_at
				RETURNING id
				""").param("me", userId).param("to", friendId).param("game", game).param("ttl", INVITE_TTL).query(Long.class).single();
		return invites(userId, false).stream().filter((i) -> i.id() == id).findFirst().orElseThrow();
	}

	/** 내가 보낸 초대 취소 또는 받은 초대 거절. */
	@Transactional
	public void closeInvite(long userId, long inviteId, boolean mine) {
		int done = jdbc.sql("""
				UPDATE game_invites SET status = CASE WHEN :mine THEN 'CANCELLED' ELSE 'DECLINED' END, responded_at = now()
				WHERE id = :id AND status = 'PENDING' AND (CASE WHEN :mine THEN from_user_id ELSE to_user_id END) = :me
				""").param("id", inviteId).param("me", userId).param("mine", mine).update();
		if (done == 0) throw ApiException.notFound("INVITE_NOT_FOUND", "기다리는 초대가 없어요.");
	}

	/**
	 * 받은 초대 수락: 보낸 사람이 방장인 방을 만들고 나를 앉힌 뒤 방 번호를 돌려준다. 한 트랜잭션이라 어느 한쪽이 앉을 수 없으면
	 * (칩 부족·다른 포커 방에 앉아 있음 등) 방도 만들어지지 않는다. 방 만들기·앉기의 요청 ID는 초대 번호로 정해 다시 눌러도 한 번만 된다.
	 */
	@Transactional
	public Started acceptInvite(long userId, long inviteId) {
		// 관리자 정지·탈퇴처럼 사용자 행 → 초대 행 순서로 잠근다(반대 순서면 서로 기다리다 교착될 수 있음).
		jdbc.sql("SELECT from_user_id FROM game_invites WHERE id = :id AND to_user_id = :me").param("id", inviteId).param("me", userId)
				.query(Long.class).optional().ifPresent(inviter -> lockPair(inviter, userId));
		var invite = jdbc.sql("""
				SELECT from_user_id, to_user_id, game_type, status, room_id, expires_at > now() AS live FROM game_invites WHERE id = :id FOR UPDATE
				""").param("id", inviteId)
				.query((rs, n) -> new Object[] { rs.getLong("from_user_id"), rs.getLong("to_user_id"), rs.getString("game_type"),
						rs.getString("status"), rs.getObject("room_id"), rs.getBoolean("live") })
				.optional().orElseThrow(() -> ApiException.notFound("INVITE_NOT_FOUND", "초대를 찾을 수 없어요."));
		long from = (long) invite[0];
		String game = (String) invite[2];
		if ((long) invite[1] != userId) throw ApiException.notFound("INVITE_NOT_FOUND", "초대를 찾을 수 없어요.");
		if ("ACCEPTED".equals(invite[3])) return new Started(inviteId, game, ((Number) invite[4]).longValue());
		if (!"PENDING".equals(invite[3])) throw ApiException.conflict("INVITE_CLOSED", "취소되었거나 이미 답한 초대예요.");
		if (!(boolean) invite[5]) throw ApiException.conflict("INVITE_EXPIRED", "시간이 지난 초대예요. 친구에게 다시 보내 달라고 해 주세요.");
		// 두 사람 행을 잠근 상태(위, 관리자 정지·탈퇴와 한 줄로 세움)에서 초대한 사람이 아직 정상 계정이고 친구인지 다시 본다.
		// 예전에는 확인하지 않아 정지된 회원이 방장인 방이 만들어지고, 받은 사람은 시작할 수 없는 방에 갇힐 수 있었다(2026-11-11 점검 ⑥).
		var friendship = relation(from, userId);
		if (!active(from) || friendship == null || !"ACCEPTED".equals(friendship.status())) {
			throw ApiException.conflict("INVITE_CLOSED", "초대한 친구가 지금 함께할 수 없어요. 초대가 취소되었어요.");
		}

		String name = roomName(from, userId);
		UUID create = UUID.nameUUIDFromBytes(("friend-invite-create-" + inviteId).getBytes(StandardCharsets.UTF_8));
		UUID join = UUID.nameUUIDFromBytes(("friend-invite-join-" + inviteId).getBytes(StandardCharsets.UTF_8));
		long roomId;
		try {
			roomId = switch (game) {
			case "SEVEN_POKER" -> sevenPoker.createRoom(from, new SevenPokerService.CreateRoomRequest(create, name)).roomId();
			case "HILO" -> hilo.createRoom(from, new HiLoService.CreateRoomRequest(create, name)).roomId();
			default -> holdem.createRoom(from, new HoldemService.CreateRoomRequest(create, name)).roomId();
			};
		} catch (ApiException e) {
			throw new ApiException(e.status(), e.code(), "초대한 친구가 지금 방을 만들 수 없어요: " + e.getMessage());
		}
		switch (game) {
		case "SEVEN_POKER" -> sevenPoker.join(userId, roomId, new SevenPokerService.RoomRequest(join));
		case "HILO" -> hilo.join(userId, roomId, new HiLoService.RoomRequest(join));
		default -> holdem.join(userId, roomId, new HoldemService.RoomRequest(join));
		}
		jdbc.sql("UPDATE game_invites SET status = 'ACCEPTED', room_id = :room, responded_at = now() WHERE id = :id")
				.param("room", roomId).param("id", inviteId).update();
		return new Started(inviteId, game, roomId);
	}

	/** 방 이름은 "보낸 사람 & 받은 사람"(30자 안). */
	private String roomName(long from, long to) {
		List<String> names = jdbc.sql("SELECT nickname FROM users WHERE id IN (:a, :b) ORDER BY id = :a DESC")
				.param("a", from).param("b", to).query(String.class).list();
		String name = String.join(" & ", names);
		return name.length() > 30 ? name.substring(0, 30).strip() : name;
	}

	private record Relation(String status, long requesterId) {
	}

	private Relation relation(long a, long b) {
		return jdbc.sql("SELECT status, requester_id FROM friendships WHERE user_low = LEAST(:a, :b) AND user_high = GREATEST(:a, :b)")
				.param("a", a).param("b", b).query((rs, n) -> new Relation(rs.getString("status"), rs.getLong("requester_id")))
				.optional().orElse(null);
	}

	/** 동시에 서로 요청해도 한 줄만 생기게 두 사람 행을 id 순서로 잠근다. */
	private void lockPair(long a, long b) {
		jdbc.sql("SELECT id FROM users WHERE id IN (:a, :b) ORDER BY id FOR UPDATE").param("a", a).param("b", b).query(Long.class).list();
	}

	private boolean active(long userId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM users WHERE id = :id AND status = 'ACTIVE')").param("id", userId)
				.query(Boolean.class).single();
	}

	private int relations(long userId) {
		return jdbc.sql("SELECT count(*) FROM friendships WHERE :me IN (user_low, user_high)").param("me", userId)
				.query(Integer.class).single();
	}

	private static Person person(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
		return new Person(rs.getLong("id"), rs.getString("nickname"), rs.getString("name_frame"), rs.getString("name_color"));
	}
}
