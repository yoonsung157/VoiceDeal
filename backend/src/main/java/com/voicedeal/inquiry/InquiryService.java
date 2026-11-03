package com.voicedeal.inquiry;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.voicedeal.admin.AdminAccess;
import com.voicedeal.admin.AdminService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.user.UserRepository;

/**
 * 회원 문의와 관리자 답변. 남기기와 답하기는 요청 ID로 재전송해도 한 번만 처리된다.
 * 답하면 그 회원에게 칩 없는 관리자 메시지를 보내 상단 메시지함에서 알 수 있게 한다.
 * 답할 필요 없는 문의는 답변 없이 닫을 수 있다(무시). 닫은 문의는 답변 대기에서 빠지고 회원에게 알리지 않는다.
 */
@Service
@Profile("!skeleton")
public class InquiryService {
    /** 답변을 기다리는 문의는 회원마다 이만큼만 받는다. */
    public static final int MAX_OPEN = 3;
    static final String ACTION_ASK = "INQUIRY";
    static final String ACTION_ANSWER = "INQUIRY_ANSWER";
    static final String ACTION_IGNORE = "INQUIRY_IGNORE";
    /** 답변 대기: 답도 없고 닫지도 않은 문의. */
    private static final String WAITING = "answer IS NULL AND ignored_at IS NULL";
    private static final int PAGE_SIZE = 20;
    private static final int ADMIN_PAGE_SIZE = 25;
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminAccess access;
    private final IdempotentRequests requests;

    public InquiryService(JdbcClient jdbc, UserRepository users, AdminAccess access, IdempotentRequests requests) {
        this.jdbc = jdbc; this.users = users; this.access = access; this.requests = requests;
    }

    public record AskResult(UUID requestId, long inquiryId) {}
    public record AnswerResult(UUID requestId, long inquiryId, Long messageId) {}
    public record IgnoreResult(UUID requestId, long inquiryId, boolean ignored) {}
    public record Item(long id, String title, String body, String createdAt, String answer, String answeredAt, String ignoredAt) {}
    public record Mine(List<Item> items, long total, long open, int page, int pageSize) {}

    @Transactional
    public AskResult ask(long userId, UUID requestId, String rawTitle, String rawBody) {
        if (requestId == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
        String title = text(rawTitle, 60, "INVALID_TITLE", "제목을 1~60자로 입력해 주세요.");
        String body = text(rawBody, 1000, "INVALID_BODY", "내용을 1~1,000자로 입력해 주세요.");
        // 회원 행을 잠가 같은 요청의 재전송이나 동시 문의가 개수 제한을 함께 넘지 못하게 한다.
        users.lockAccount(userId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        String hash = RequestHash.of(ACTION_ASK, "title=" + title, "body=" + body);
        var replay = requests.replay(userId, requestId, ACTION_ASK, hash, AskResult.class);
        if (replay.isPresent()) return replay.get();
        long open = jdbc.sql("SELECT count(*) FROM inquiries WHERE user_id=:user AND " + WAITING).param("user", userId).query(Long.class).single();
        if (open >= MAX_OPEN) throw ApiException.conflict("TOO_MANY_OPEN", "답변을 기다리는 문의가 " + MAX_OPEN + "개 있어요. 답변을 받은 뒤 다시 남겨 주세요.");
        long action = requests.begin(userId, requestId, ACTION_ASK, hash);
        long id = jdbc.sql("INSERT INTO inquiries(user_id,action_request_id,title,body) VALUES(:user,:action,:title,:body) RETURNING id")
            .param("user", userId).param("action", action).param("title", title).param("body", body).query(Long.class).single();
        var result = new AskResult(requestId, id);
        requests.complete(action, result);
        return result;
    }

    @Transactional(readOnly = true)
    public Mine mine(long userId, int page) {
        checkPage(page);
        var counts = jdbc.sql("SELECT count(*) AS total, count(*) FILTER (WHERE " + WAITING + ") AS open FROM inquiries WHERE user_id=:user")
            .param("user", userId).query().singleRow();
        List<Item> items = jdbc.sql("""
            SELECT id, title, body, created_at::text AS created_at, answer, answered_at::text AS answered_at, ignored_at::text AS ignored_at
            FROM inquiries WHERE user_id=:user ORDER BY id DESC LIMIT :limit OFFSET :offset
            """).param("user", userId).param("limit", PAGE_SIZE).param("offset", (long) page * PAGE_SIZE)
            .query((rs, n) -> new Item(rs.getLong("id"), rs.getString("title"), rs.getString("body"), rs.getString("created_at"),
                rs.getString("answer"), rs.getString("answered_at"), rs.getString("ignored_at"))).list();
        return new Mine(items, ((Number) counts.get("total")).longValue(), ((Number) counts.get("open")).longValue(), page, PAGE_SIZE);
    }

    /** status: OPEN(답변 대기), ANSWERED, IGNORED(답변 없이 닫음), ALL. 오래 기다린 문의를 먼저 보도록 대기 목록만 오래된 순이다. */
    @Transactional(readOnly = true)
    public AdminService.Page list(String status, int page) {
        checkPage(page);
        String where = switch (status) {
            case "OPEN" -> "WHERE q.answer IS NULL AND q.ignored_at IS NULL";
            case "ANSWERED" -> "WHERE q.answer IS NOT NULL";
            case "IGNORED" -> "WHERE q.ignored_at IS NOT NULL";
            case "ALL" -> "";
            default -> throw ApiException.badRequest("INVALID_STATUS", "문의 상태를 확인해 주세요.");
        };
        String order = "OPEN".equals(status) ? "q.id ASC" : "q.id DESC";
        long total = jdbc.sql("SELECT count(*) FROM inquiries q " + where).query(Long.class).single();
        List<Map<String, Object>> rows = jdbc.sql("""
            SELECT q.id, q.title, q.body, q.created_at::text AS created_at, q.answer, q.answered_at::text AS answered_at,
                u.id AS user_id, u.login_id, u.nickname, u.status AS user_status, admin.login_id AS answered_by_login_id,
                q.ignored_at::text AS ignored_at, ignorer.login_id AS ignored_by_login_id
            FROM inquiries q JOIN users u ON u.id=q.user_id LEFT JOIN users admin ON admin.id=q.answered_by
            LEFT JOIN users ignorer ON ignorer.id=q.ignored_by
            """ + where + " ORDER BY " + order + " LIMIT :limit OFFSET :offset")
            .param("limit", ADMIN_PAGE_SIZE).param("offset", (long) page * ADMIN_PAGE_SIZE).query().listOfRows();
        return new AdminService.Page(rows, total, page, ADMIN_PAGE_SIZE);
    }

    /** 답변을 쓰거나 고친다. 닫은 문의에 답하면 닫힘 표시를 지운다. 탈퇴한 회원에게는 답변만 남기고 메시지는 보내지 않는다. */
    @Transactional
    public AnswerResult answer(long adminId, long id, UUID requestId, String rawAnswer) {
        if (requestId == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
        String answer = text(rawAnswer, 1000, "INVALID_ANSWER", "답변을 1~1,000자로 입력해 주세요.");
        users.lockAccount(adminId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        access.require(adminId);
        String hash = RequestHash.of(ACTION_ANSWER, "inquiry=" + id, "answer=" + answer);
        var replay = requests.replay(adminId, requestId, ACTION_ANSWER, hash, AnswerResult.class);
        if (replay.isPresent()) return replay.get();
        var row = jdbc.sql("""
            SELECT q.user_id, q.title, q.answer IS NOT NULL AS answered, u.status='ACTIVE' AS active
            FROM inquiries q JOIN users u ON u.id=q.user_id WHERE q.id=:id FOR UPDATE OF q
            """).param("id", id).query().listOfRows().stream().findFirst()
            .orElseThrow(() -> ApiException.notFound("INQUIRY_NOT_FOUND", "문의를 찾을 수 없습니다."));
        long action = requests.begin(adminId, requestId, ACTION_ANSWER, hash);
        jdbc.sql("UPDATE inquiries SET answer=:answer, answered_by=:admin, answered_at=now(), ignored_by=NULL, ignored_at=NULL WHERE id=:id")
            .param("answer", answer).param("admin", adminId).param("id", id).update();
        Long messageId = null;
        if (Boolean.TRUE.equals(row.get("active"))) {
            String prefix = Boolean.TRUE.equals(row.get("answered")) ? "문의 답변 수정: " : "문의 답변: ";
            String title = prefix + row.get("title");
            if (title.length() > 60) title = title.substring(0, 59) + "…";
            messageId = jdbc.sql("""
                INSERT INTO admin_messages(admin_user_id,action_request_id,audience,title,body,chip_amount)
                VALUES(:admin,:action,'USER',:title,:body,0) RETURNING id
                """).param("admin", adminId).param("action", action).param("title", title).param("body", answer).query(Long.class).single();
            jdbc.sql("INSERT INTO user_messages(message_id,user_id) VALUES(:message,:user)")
                .param("message", messageId).param("user", ((Number) row.get("user_id")).longValue()).update();
        }
        var result = new AnswerResult(requestId, id, messageId);
        requests.complete(action, result);
        return result;
    }

    /** 답변 없이 닫거나(ignored=true) 다시 연다. 회원에게 메시지는 보내지 않는다. 이미 답한 문의는 닫지 않는다. */
    @Transactional
    public IgnoreResult ignore(long adminId, long id, UUID requestId, Boolean ignored) {
        if (requestId == null || ignored == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId와 ignored가 필요합니다.");
        users.lockAccount(adminId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        access.require(adminId);
        String hash = RequestHash.of(ACTION_IGNORE, "inquiry=" + id, "ignored=" + ignored);
        var replay = requests.replay(adminId, requestId, ACTION_IGNORE, hash, IgnoreResult.class);
        if (replay.isPresent()) return replay.get();
        var answered = jdbc.sql("SELECT answer IS NOT NULL FROM inquiries WHERE id=:id FOR UPDATE").param("id", id).query(Boolean.class)
            .optional().orElseThrow(() -> ApiException.notFound("INQUIRY_NOT_FOUND", "문의를 찾을 수 없습니다."));
        if (ignored && answered) throw ApiException.conflict("ALREADY_ANSWERED", "이미 답한 문의는 닫을 수 없어요.");
        long action = requests.begin(adminId, requestId, ACTION_IGNORE, hash);
        jdbc.sql(ignored
                ? "UPDATE inquiries SET ignored_by=:admin, ignored_at=coalesce(ignored_at, now()) WHERE id=:id"
                : "UPDATE inquiries SET ignored_by=NULL, ignored_at=NULL WHERE id=:id")
            .param("admin", adminId).param("id", id).update();
        var result = new IgnoreResult(requestId, id, ignored);
        requests.complete(action, result);
        return result;
    }

    private static String text(String raw, int max, String code, String message) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty() || value.length() > max) throw ApiException.badRequest(code, message);
        return value;
    }
    private static void checkPage(int page) {
        if (page < 0 || page > 10000) throw ApiException.badRequest("INVALID_PAGE", "페이지 번호를 확인해 주세요.");
    }
}
