package com.voicedeal.message;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.voicedeal.admin.AdminAccess;
import com.voicedeal.admin.AdminService;
import com.voicedeal.blackjack.BlackjackService;
import com.voicedeal.videopoker.VideoPokerService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

/**
 * 관리자 메시지 보내기와 회원 메시지함. 붙인 칩은 보낼 때가 아니라 회원이 받기를 누를 때 잔액·원장에 들어간다.
 * 보내기와 받기는 요청 ID로 재전송해도 한 번만 처리된다.
 */
@Service
@Profile("!skeleton")
public class MessageService {
    public static final long MAX_CHIPS = 10_000_000L;
    static final String ACTION_SEND = "ADMIN_MESSAGE";
    static final String ACTION_CLAIM = "MESSAGE_CLAIM";
    private static final int ADMIN_PAGE_SIZE = 25;
    private static final int INBOX_PAGE_SIZE = 20;
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminAccess access;
    private final IdempotentRequests requests;
    private final GameSessionRepository sessions;
    private final BlackjackService blackjack;
    private final VideoPokerService videoPoker;

    public MessageService(JdbcClient jdbc, UserRepository users, AdminAccess access, IdempotentRequests requests,
            GameSessionRepository sessions, BlackjackService blackjack, VideoPokerService videoPoker) {
        this.jdbc = jdbc; this.users = users; this.access = access; this.requests = requests; this.sessions = sessions; this.blackjack = blackjack;
        this.videoPoker = videoPoker;
    }

    /** userId가 null이면 지금 활성인 회원 전체에게 보낸다. */
    public record SendCommand(UUID requestId, Long userId, String title, String body, Long chips) {}
    public record SendResult(UUID requestId, long messageId, String audience, long recipients, long chips) {}
    public record InboxItem(long id, String title, String body, long chips, String createdAt, boolean read, boolean claimed) {}
    public record Inbox(List<InboxItem> items, long total, long unread, long unclaimed, int page, int pageSize) {}
    public record ClaimResult(UUID requestId, long messageId, long amount, long balanceAfter) {}
    public record DeleteResult(long deleted, long kept) {}

    @Transactional
    public SendResult send(long adminId, SendCommand command) {
        if (command.requestId() == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
        String title = command.title() == null ? "" : command.title().strip();
        String body = command.body() == null ? "" : command.body().strip();
        long chips = command.chips() == null ? 0 : command.chips();
        if (title.isEmpty() || title.length() > 60) throw ApiException.badRequest("INVALID_TITLE", "제목을 1~60자로 입력해 주세요.");
        if (body.isEmpty() || body.length() > 1000) throw ApiException.badRequest("INVALID_BODY", "내용을 1~1,000자로 입력해 주세요.");
        if (chips < 0 || chips > MAX_CHIPS) throw ApiException.badRequest("INVALID_CHIPS", "보낼 칩은 0~10,000,000 사이의 정수여야 합니다.");
        Long target = command.userId();
        if (target != null && target <= 0) throw ApiException.badRequest("INVALID_USER", "회원 번호를 확인해 주세요.");
        // 관리자 행을 잠가 같은 관리자의 요청 ID 재전송이 동시에 와도 한 번만 처리한다.
        users.lockAccount(adminId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        access.require(adminId);
        String audience = target == null ? "ALL" : "USER";
        String hash = RequestHash.of(ACTION_SEND, "target=" + (target == null ? "ALL" : target), "chips=" + chips, "title=" + title, "body=" + body);
        var replay = requests.replay(adminId, command.requestId(), ACTION_SEND, hash, SendResult.class);
        if (replay.isPresent()) return replay.get();
        if (target != null) {
            var account = users.findAccount(target).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
            if (!account.isActive()) throw ApiException.conflict("ACCOUNT_INACTIVE", "탈퇴한 회원에게는 보낼 수 없습니다.");
        }
        long action = requests.begin(adminId, command.requestId(), ACTION_SEND, hash);
        long messageId = jdbc.sql("""
            INSERT INTO admin_messages(admin_user_id,action_request_id,audience,title,body,chip_amount)
            VALUES(:admin,:action,:audience,:title,:body,:chips) RETURNING id
            """).param("admin", adminId).param("action", action).param("audience", audience).param("title", title)
            .param("body", body).param("chips", chips).query(Long.class).single();
        long recipients = target == null
            ? jdbc.sql("INSERT INTO user_messages(message_id,user_id) SELECT :message, id FROM users WHERE status='ACTIVE'")
                .param("message", messageId).update()
            : jdbc.sql("INSERT INTO user_messages(message_id,user_id) VALUES(:message,:user)")
                .param("message", messageId).param("user", target).update();
        var result = new SendResult(command.requestId(), messageId, audience, recipients, chips);
        requests.complete(action, result);
        return result;
    }

    /** 보낸 메시지와 받은 사람·읽음·받기 수. */
    @Transactional(readOnly = true)
    public AdminService.Page sent(int page) {
        if (page < 0 || page > 10000) throw ApiException.badRequest("INVALID_PAGE", "페이지 번호를 확인해 주세요.");
        long total = jdbc.sql("SELECT count(*) FROM admin_messages").query(Long.class).single();
        List<Map<String, Object>> rows = jdbc.sql("""
            SELECT m.id, m.audience, m.title, m.body, m.chip_amount, m.created_at::text AS created_at,
                admin.login_id AS admin_login_id, target.id AS target_user_id, target.login_id AS target_login_id,
                count(um.id) AS recipients, count(um.read_at) AS read_count, count(um.claimed_at) AS claimed_count
            FROM admin_messages m JOIN users admin ON admin.id=m.admin_user_id
            LEFT JOIN user_messages um ON um.message_id=m.id
            LEFT JOIN users target ON m.audience='USER' AND target.id=um.user_id
            GROUP BY m.id, admin.login_id, target.id, target.login_id
            ORDER BY m.id DESC LIMIT :limit OFFSET :offset
            """).param("limit", ADMIN_PAGE_SIZE).param("offset", (long) page * ADMIN_PAGE_SIZE).query().listOfRows();
        return new AdminService.Page(rows, total, page, ADMIN_PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public Inbox inbox(long userId, int page) {
        if (page < 0 || page > 10000) throw ApiException.badRequest("INVALID_PAGE", "페이지 번호를 확인해 주세요.");
        var counts = jdbc.sql("""
            SELECT count(*) AS total, count(*) FILTER (WHERE um.read_at IS NULL) AS unread,
                count(*) FILTER (WHERE m.chip_amount > 0 AND um.claimed_at IS NULL) AS unclaimed
            FROM user_messages um JOIN admin_messages m ON m.id=um.message_id WHERE um.user_id=:user AND um.deleted_at IS NULL
            """).param("user", userId).query().singleRow();
        List<InboxItem> items = jdbc.sql("""
            SELECT um.id, m.title, m.body, m.chip_amount, m.created_at::text AS created_at,
                um.read_at IS NOT NULL AS read, um.claimed_at IS NOT NULL AS claimed
            FROM user_messages um JOIN admin_messages m ON m.id=um.message_id
            WHERE um.user_id=:user AND um.deleted_at IS NULL ORDER BY um.id DESC LIMIT :limit OFFSET :offset
            """).param("user", userId).param("limit", INBOX_PAGE_SIZE).param("offset", (long) page * INBOX_PAGE_SIZE)
            .query((rs, n) -> new InboxItem(rs.getLong("id"), rs.getString("title"), rs.getString("body"), rs.getLong("chip_amount"),
                rs.getString("created_at"), rs.getBoolean("read"), rs.getBoolean("claimed"))).list();
        return new Inbox(items, ((Number) counts.get("total")).longValue(), ((Number) counts.get("unread")).longValue(),
            ((Number) counts.get("unclaimed")).longValue(), page, INBOX_PAGE_SIZE);
    }

    /** 이미 읽은 메시지도 성공으로 본다. 다른 회원의 메시지는 없는 것으로 답한다. */
    @Transactional
    public void markRead(long userId, long id) {
        int found = jdbc.sql("UPDATE user_messages SET read_at=coalesce(read_at, now()) WHERE id=:id AND user_id=:user AND deleted_at IS NULL")
            .param("id", id).param("user", userId).update();
        if (found == 0) throw notFound();
    }

    /**
     * 붙은 칩을 잔액에 더한다. 잔액 수정과 같은 이유로 진행 중인 게임·포커 착석 중에는 받지 않는다.
     * 회원 잔액 행을 먼저 잠가 같은 메시지를 두 번 받지 못하게 한다.
     */
    @Transactional
    public ClaimResult claim(long userId, long id, UUID requestId) {
        if (requestId == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
        long balance = users.lockBalance(userId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        String hash = RequestHash.of(ACTION_CLAIM, "message=" + id);
        var replay = requests.replay(userId, requestId, ACTION_CLAIM, hash, ClaimResult.class);
        if (replay.isPresent()) return replay.get();
        var row = jdbc.sql("""
            SELECT m.chip_amount, um.claimed_at IS NOT NULL AS claimed FROM user_messages um JOIN admin_messages m ON m.id=um.message_id
            WHERE um.id=:id AND um.user_id=:user AND um.deleted_at IS NULL FOR UPDATE OF um
            """).param("id", id).param("user", userId).query().listOfRows().stream().findFirst().orElseThrow(MessageService::notFound);
        long chips = ((Number) row.get("chip_amount")).longValue();
        if (chips == 0) throw ApiException.badRequest("NO_CHIPS", "칩이 없는 메시지입니다.");
        if (Boolean.TRUE.equals(row.get("claimed"))) throw ApiException.conflict("ALREADY_CLAIMED", "이미 받은 칩입니다.");
        balance = blackjack.closeIdleRound(userId, balance);
        balance = videoPoker.closeIdleRound(userId, balance);
        if (sessions.hasUnsettledBet(userId) || sessions.findOpenSeat(userId, "SEVEN_POKER").isPresent())
            throw ApiException.conflict("GAME_IN_PROGRESS", "진행 중인 게임을 끝내고 포커 자리에서 나온 뒤 받아 주세요.");
        long after = balance + chips;
        if (after > AdminService.MAX_BALANCE) throw ApiException.conflict("BALANCE_LIMIT", "잔액 한도를 넘어 받을 수 없습니다.");
        long action = requests.begin(userId, requestId, ACTION_CLAIM, hash);
        users.updateBalance(userId, after);
        long transaction = jdbc.sql("""
            INSERT INTO chip_transactions(user_id,action_request_id,type,amount,balance_after)
            VALUES(:user,:action,'MESSAGE_GIFT',:amount,:balance) RETURNING id
            """).param("user", userId).param("action", action).param("amount", chips).param("balance", after).query(Long.class).single();
        jdbc.sql("UPDATE user_messages SET read_at=coalesce(read_at, now()), claimed_at=now(), claim_transaction_id=:transaction WHERE id=:id")
            .param("transaction", transaction).param("id", id).update();
        var result = new ClaimResult(requestId, id, chips, after);
        requests.complete(action, result);
        return result;
    }

    /**
     * 읽은 메시지(onlyRead) 또는 전체를 회원 목록에서 지운다. 받지 않은 칩이 붙은 메시지는 칩을 잃지 않게 남기고 그 수를 알려 준다.
     * 받기와 겹치면 받기가 잠근 행을 기다린 뒤 받은 상태로 판단한다.
     */
    @Transactional
    public DeleteResult delete(long userId, boolean onlyRead) {
        String scope = onlyRead ? " AND um.read_at IS NOT NULL" : "";
        long deleted = jdbc.sql("""
            UPDATE user_messages um SET deleted_at=now() FROM admin_messages m
            WHERE m.id=um.message_id AND um.user_id=:user AND um.deleted_at IS NULL
                AND (m.chip_amount = 0 OR um.claimed_at IS NOT NULL)""" + scope)
            .param("user", userId).update();
        long kept = jdbc.sql("""
            SELECT count(*) FROM user_messages um JOIN admin_messages m ON m.id=um.message_id
            WHERE um.user_id=:user AND um.deleted_at IS NULL AND m.chip_amount > 0 AND um.claimed_at IS NULL""" + scope)
            .param("user", userId).query(Long.class).single();
        return new DeleteResult(deleted, kept);
    }

    private static ApiException notFound() {
        return ApiException.notFound("MESSAGE_NOT_FOUND", "메시지를 찾을 수 없습니다.");
    }
}
