package com.voicedeal.notice;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.voicedeal.admin.AdminAccess;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.user.UserRepository;

/**
 * 모든 화면 위 공지 띠. 지금 기간 안이고 내리지 않은 공지 중 가장 늦게 시작한 하나를 누구에게나 보여 준다.
 * 올리기·내리기는 관리자만 하고, 같은 요청 ID를 다시 보내면 처음 결과를 돌려준다.
 */
@Service
@Profile("!skeleton")
public class NoticeService {
    static final String ACTION_CREATE = "NOTICE_CREATE";
    static final String ACTION_CLOSE = "NOTICE_CLOSE";
    static final int MAX_BODY = 200;
    /** 공지는 짧은 안내용이다. 오래 걸어 두는 일을 막는다. */
    static final Duration MAX_PERIOD = Duration.ofDays(30);

    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminAccess access;
    private final IdempotentRequests requests;

    public NoticeService(JdbcClient jdbc, UserRepository users, AdminAccess access, IdempotentRequests requests) {
        this.jdbc = jdbc; this.users = users; this.access = access; this.requests = requests;
    }

    public record Notice(long id, String body, String startsAt, String endsAt) {}
    public record Current(Notice notice) {}
    public record AdminItem(long id, String body, String startsAt, String endsAt, String createdAt, String createdBy,
            String closedAt, String closedBy, boolean showing) {}
    public record Created(UUID requestId, Notice notice) {}
    public record Closed(UUID requestId, long noticeId) {}

    @Transactional(readOnly = true)
    public Current current() {
        return new Current(jdbc.sql("""
                SELECT id, body, starts_at::text AS starts_at, ends_at::text AS ends_at FROM site_notices
                WHERE closed_at IS NULL AND starts_at <= now() AND ends_at > now()
                ORDER BY starts_at DESC, id DESC LIMIT 1
                """).query((rs, row) -> new Notice(rs.getLong("id"), rs.getString("body"), rs.getString("starts_at"), rs.getString("ends_at")))
            .optional().orElse(null));
    }

    /** 최근 공지 20개(관리자 화면). showing은 지금 띠에 보이는 그 공지인지. */
    @Transactional(readOnly = true)
    public List<AdminItem> recent() {
        Notice live = current().notice();
        long showing = live == null ? -1 : live.id();
        return jdbc.sql("""
                SELECT n.id, n.body, n.starts_at::text AS starts_at, n.ends_at::text AS ends_at, n.created_at::text AS created_at,
                       c.login_id AS created_by, n.closed_at::text AS closed_at, x.login_id AS closed_by
                FROM site_notices n JOIN users c ON c.id = n.created_by LEFT JOIN users x ON x.id = n.closed_by
                ORDER BY n.id DESC LIMIT 20
                """).query((rs, row) -> new AdminItem(rs.getLong("id"), rs.getString("body"), rs.getString("starts_at"), rs.getString("ends_at"),
                    rs.getString("created_at"), rs.getString("created_by"), rs.getString("closed_at"), rs.getString("closed_by"),
                    showing == rs.getLong("id"))).list();
    }

    /** startsAt이 없거나 지난 시각이면 지금부터. 시각은 시간대가 붙은 ISO 문자열(예: 2026-11-12T15:00:00+09:00, ...Z). */
    @Transactional
    public Created create(long adminId, UUID requestId, String rawBody, String rawStartsAt, String rawEndsAt) {
        if (requestId == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
        String body = rawBody == null ? "" : rawBody.strip().replaceAll("\\s+", " ");
        if (body.isEmpty() || body.length() > MAX_BODY) throw ApiException.badRequest("INVALID_NOTICE", "공지는 1~" + MAX_BODY + "자로 적어 주세요.");
        OffsetDateTime startsAt = rawStartsAt == null || rawStartsAt.isBlank() ? null : time(rawStartsAt);
        OffsetDateTime endsAt = time(rawEndsAt);
        users.lockAccount(adminId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        access.require(adminId);
        String hash = RequestHash.of(ACTION_CREATE, "body=" + body, "startsAt=" + (startsAt == null ? "" : startsAt.toInstant()), "endsAt=" + endsAt.toInstant());
        var replay = requests.replay(adminId, requestId, ACTION_CREATE, hash, Created.class);
        if (replay.isPresent()) return replay.get();
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime from = startsAt == null || startsAt.isBefore(now) ? now : startsAt;
        if (!endsAt.isAfter(from)) throw ApiException.badRequest("INVALID_PERIOD", "끝나는 시각은 시작보다 뒤로 정해 주세요.");
        if (Duration.between(from, endsAt).compareTo(MAX_PERIOD) > 0) throw ApiException.badRequest("INVALID_PERIOD", "공지는 30일까지만 걸 수 있어요.");
        long action = requests.begin(adminId, requestId, ACTION_CREATE, hash);
        Notice notice = jdbc.sql("""
                INSERT INTO site_notices (body, starts_at, ends_at, created_by) VALUES (:body, :startsAt, :endsAt, :admin)
                RETURNING id, body, starts_at::text AS starts_at, ends_at::text AS ends_at
                """).param("body", body).param("startsAt", from).param("endsAt", endsAt).param("admin", adminId)
            .query((rs, row) -> new Notice(rs.getLong("id"), rs.getString("body"), rs.getString("starts_at"), rs.getString("ends_at"))).single();
        var result = new Created(requestId, notice);
        requests.complete(action, result);
        return result;
    }

    /** 공지를 내린다. 이미 내렸거나 기간이 지난 공지도 성공으로 본다. */
    @Transactional
    public Closed close(long adminId, long id, UUID requestId) {
        if (requestId == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
        users.lockAccount(adminId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        access.require(adminId);
        String hash = RequestHash.of(ACTION_CLOSE, "notice=" + id);
        var replay = requests.replay(adminId, requestId, ACTION_CLOSE, hash, Closed.class);
        if (replay.isPresent()) return replay.get();
        jdbc.sql("SELECT id FROM site_notices WHERE id=:id FOR UPDATE").param("id", id).query(Long.class).optional()
            .orElseThrow(() -> ApiException.notFound("NOTICE_NOT_FOUND", "공지를 찾을 수 없습니다."));
        long action = requests.begin(adminId, requestId, ACTION_CLOSE, hash);
        jdbc.sql("UPDATE site_notices SET closed_at=now(), closed_by=:admin WHERE id=:id AND closed_at IS NULL")
            .param("admin", adminId).param("id", id).update();
        var result = new Closed(requestId, id);
        requests.complete(action, result);
        return result;
    }

    private static OffsetDateTime time(String raw) {
        if (raw == null || raw.isBlank()) throw ApiException.badRequest("INVALID_PERIOD", "끝나는 시각을 정해 주세요.");
        try { return OffsetDateTime.parse(raw.strip()); }
        catch (DateTimeParseException e) { throw ApiException.badRequest("INVALID_PERIOD", "시각 형식을 확인해 주세요."); }
    }
}
