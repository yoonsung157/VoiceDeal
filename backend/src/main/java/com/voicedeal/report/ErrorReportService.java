package com.voicedeal.report;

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
import tools.jackson.databind.ObjectMapper;

/**
 * 회원 오류 신고. 회원이 쓴 설명과 브라우저가 모아 둔 최근 화면 오류(최대 20줄)를 함께 남긴다.
 * 남기기는 요청 ID로 재전송해도 한 번만 처리되고, 한 회원은 1시간에 5번까지 남길 수 있다(도배 방지).
 * 관리자는 목록을 보고 처리 완료로 바꾸거나 되돌린다.
 */
@Service
@Profile("!skeleton")
public class ErrorReportService {
    static final String ACTION_REPORT = "ERROR_REPORT";
    static final String ACTION_RESOLVE = "ERROR_REPORT_RESOLVE";
    static final int HOURLY_LIMIT = 5;
    static final int MAX_CLIENT_ERRORS = 20;
    private static final int ADMIN_PAGE_SIZE = 25;
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminAccess access;
    private final IdempotentRequests requests;
    private final ObjectMapper mapper;

    public ErrorReportService(JdbcClient jdbc, UserRepository users, AdminAccess access, IdempotentRequests requests, ObjectMapper mapper) {
        this.jdbc = jdbc; this.users = users; this.access = access; this.requests = requests; this.mapper = mapper;
    }

    public record Report(String message, String route, String userAgent, String appVersion, List<String> clientErrors) {}
    public record ReportResult(UUID requestId, long reportId) {}
    public record ResolveResult(UUID requestId, long reportId, boolean resolved) {}

    @Transactional
    public ReportResult report(long userId, UUID requestId, Report raw) {
        if (requestId == null || raw == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
        String message = raw.message() == null ? "" : raw.message().strip();
        if (message.isEmpty() || message.length() > 1000) throw ApiException.badRequest("INVALID_MESSAGE", "어떤 문제가 있었는지 1~1,000자로 적어 주세요.");
        String route = cut(raw.route(), 200), userAgent = cut(raw.userAgent(), 300), version = cut(raw.appVersion(), 60);
        List<String> errors = raw.clientErrors() == null ? List.of() : raw.clientErrors().stream()
            .filter(line -> line != null && !line.isBlank()).map(line -> cut(line, 500)).limit(MAX_CLIENT_ERRORS).toList();
        users.lockAccount(userId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        String errorsJson = mapper.writeValueAsString(errors);
        String hash = RequestHash.of(ACTION_REPORT, "message=" + message, "route=" + route, "errors=" + errorsJson);
        var replay = requests.replay(userId, requestId, ACTION_REPORT, hash, ReportResult.class);
        if (replay.isPresent()) return replay.get();
        long recent = jdbc.sql("SELECT count(*) FROM error_reports WHERE user_id=:user AND created_at > now() - interval '1 hour'")
            .param("user", userId).query(Long.class).single();
        if (recent >= HOURLY_LIMIT)
            throw ApiException.conflict("TOO_MANY_REPORTS", "오류 신고는 1시간에 " + HOURLY_LIMIT + "번까지 남길 수 있어요. 잠시 뒤 다시 남겨 주세요.");
        long action = requests.begin(userId, requestId, ACTION_REPORT, hash);
        long id = jdbc.sql("""
            INSERT INTO error_reports(user_id,action_request_id,message,route,user_agent,app_version,client_errors)
            VALUES(:user,:action,:message,:route,:agent,:version,CAST(:errors AS jsonb)) RETURNING id
            """).param("user", userId).param("action", action).param("message", message).param("route", route)
            .param("agent", userAgent).param("version", version).param("errors", errorsJson).query(Long.class).single();
        var result = new ReportResult(requestId, id);
        requests.complete(action, result);
        return result;
    }

    /** status: OPEN(처리 전), RESOLVED, ALL. 최신 순. 화면 오류 목록은 JSON 글자 그대로 준다. */
    @Transactional(readOnly = true)
    public AdminService.Page list(String status, int page) {
        if (page < 0 || page > 10000) throw ApiException.badRequest("INVALID_PAGE", "페이지 번호를 확인해 주세요.");
        String where = switch (status) {
            case "OPEN" -> "WHERE r.resolved_at IS NULL";
            case "RESOLVED" -> "WHERE r.resolved_at IS NOT NULL";
            case "ALL" -> "";
            default -> throw ApiException.badRequest("INVALID_STATUS", "신고 상태를 확인해 주세요.");
        };
        long total = jdbc.sql("SELECT count(*) FROM error_reports r " + where).query(Long.class).single();
        List<Map<String, Object>> rows = jdbc.sql("""
            SELECT r.id, r.message, r.route, r.user_agent, r.app_version, r.client_errors::text AS client_errors,
                r.created_at::text AS created_at, r.resolved_at::text AS resolved_at, resolver.login_id AS resolved_by_login_id,
                u.id AS user_id, u.login_id, u.nickname
            FROM error_reports r JOIN users u ON u.id=r.user_id LEFT JOIN users resolver ON resolver.id=r.resolved_by
            """ + where + " ORDER BY r.id DESC LIMIT :limit OFFSET :offset")
            .param("limit", ADMIN_PAGE_SIZE).param("offset", (long) page * ADMIN_PAGE_SIZE).query().listOfRows();
        return new AdminService.Page(rows, total, page, ADMIN_PAGE_SIZE);
    }

    /** 처리 완료(resolved=true)로 바꾸거나 다시 처리 전으로 되돌린다. */
    @Transactional
    public ResolveResult resolve(long adminId, long id, UUID requestId, Boolean resolved) {
        if (requestId == null || resolved == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId와 resolved가 필요합니다.");
        users.lockAccount(adminId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        access.require(adminId);
        String hash = RequestHash.of(ACTION_RESOLVE, "report=" + id, "resolved=" + resolved);
        var replay = requests.replay(adminId, requestId, ACTION_RESOLVE, hash, ResolveResult.class);
        if (replay.isPresent()) return replay.get();
        jdbc.sql("SELECT id FROM error_reports WHERE id=:id FOR UPDATE").param("id", id).query(Long.class).optional()
            .orElseThrow(() -> ApiException.notFound("REPORT_NOT_FOUND", "오류 신고를 찾을 수 없습니다."));
        long action = requests.begin(adminId, requestId, ACTION_RESOLVE, hash);
        jdbc.sql(resolved
                ? "UPDATE error_reports SET resolved_by=:admin, resolved_at=coalesce(resolved_at, now()) WHERE id=:id"
                : "UPDATE error_reports SET resolved_by=NULL, resolved_at=NULL WHERE id=:id")
            .param("admin", adminId).param("id", id).update();
        var result = new ResolveResult(requestId, id, resolved);
        requests.complete(action, result);
        return result;
    }

    private static String cut(String raw, int max) {
        String value = raw == null ? "" : raw.strip();
        return value.length() > max ? value.substring(0, max) : value;
    }
}
