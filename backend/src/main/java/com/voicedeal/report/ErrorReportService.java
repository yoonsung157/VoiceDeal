package com.voicedeal.report;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * 사진은 최대 3장, 장마다 1.5MB(JPEG·PNG·WebP, 파일 앞부분으로 형식을 확인한다)까지 함께 남길 수 있다.
 * 관리자는 목록을 보고 처리 완료로 바꾸거나 되돌린다.
 */
@Service
@Profile("!skeleton")
public class ErrorReportService {
    static final String ACTION_REPORT = "ERROR_REPORT";
    static final String ACTION_RESOLVE = "ERROR_REPORT_RESOLVE";
    static final int HOURLY_LIMIT = 5;
    static final int MAX_CLIENT_ERRORS = 20;
    static final int MAX_IMAGES = 3;
    static final int DAILY_IMAGE_LIMIT = 9;
    static final int MAX_IMAGE_BYTES = 1_572_864;
    private static final int ADMIN_PAGE_SIZE = 25;
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminAccess access;
    private final IdempotentRequests requests;
    private final ObjectMapper mapper;

    public ErrorReportService(JdbcClient jdbc, UserRepository users, AdminAccess access, IdempotentRequests requests, ObjectMapper mapper) {
        this.jdbc = jdbc; this.users = users; this.access = access; this.requests = requests; this.mapper = mapper;
    }

    /** data는 Base64(앞의 "data:image/...;base64,"는 있어도 된다). */
    public record Image(String mimeType, String data) {}
    public record Report(String message, String route, String userAgent, String appVersion, List<String> clientErrors, List<Image> images) {}
    public record StoredImage(String mimeType, byte[] data) {}
    private record Decoded(String mimeType, byte[] data) {}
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
        List<Decoded> images = decodeImages(raw.images());
        users.lockAccount(userId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        String errorsJson = mapper.writeValueAsString(errors);
        String hash = RequestHash.of(ACTION_REPORT, "message=" + message, "route=" + route, "errors=" + errorsJson,
            "images=" + String.join(",", images.stream().map(image -> image.mimeType() + ":" + sha256(image.data())).toList()));
        var replay = requests.replay(userId, requestId, ACTION_REPORT, hash, ReportResult.class);
        if (replay.isPresent()) return replay.get();
        long recent = jdbc.sql("SELECT count(*) FROM error_reports WHERE user_id=:user AND created_at > now() - interval '1 hour'")
            .param("user", userId).query(Long.class).single();
        if (recent >= HOURLY_LIMIT)
            throw ApiException.conflict("TOO_MANY_REPORTS", "오류 신고는 1시간에 " + HOURLY_LIMIT + "번까지 남길 수 있어요. 잠시 뒤 다시 남겨 주세요.");
        // 사진은 한 사람이 하루 DAILY_IMAGE_LIMIT장까지(장마다 1.5MB). 1시간 제한만으로는 하루에 수백 MB를 쌓을 수 있었다(2026-11-11 점검 ⑱).
        if (!images.isEmpty()) {
            long todayImages = jdbc.sql("""
                SELECT count(*) FROM error_report_images i JOIN error_reports r ON r.id = i.report_id
                WHERE r.user_id = :user AND r.created_at > now() - interval '1 day'
                """).param("user", userId).query(Long.class).single();
            if (todayImages + images.size() > DAILY_IMAGE_LIMIT)
                throw ApiException.conflict("TOO_MANY_IMAGES", "사진은 하루에 " + DAILY_IMAGE_LIMIT + "장까지 붙일 수 있어요. 사진 없이 남기거나 내일 다시 남겨 주세요.");
        }
        long action = requests.begin(userId, requestId, ACTION_REPORT, hash);
        long id = jdbc.sql("""
            INSERT INTO error_reports(user_id,action_request_id,message,route,user_agent,app_version,client_errors)
            VALUES(:user,:action,:message,:route,:agent,:version,CAST(:errors AS jsonb)) RETURNING id
            """).param("user", userId).param("action", action).param("message", message).param("route", route)
            .param("agent", userAgent).param("version", version).param("errors", errorsJson).query(Long.class).single();
        for (int i = 0; i < images.size(); i++) {
            jdbc.sql("INSERT INTO error_report_images(report_id,position,mime_type,data) VALUES(:report,:position,:mime,:data)")
                .param("report", id).param("position", i + 1).param("mime", images.get(i).mimeType()).param("data", images.get(i).data()).update();
        }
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
                u.id AS user_id, u.login_id, u.nickname,
                (SELECT count(*) FROM error_report_images i WHERE i.report_id = r.id) AS image_count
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

    /** 관리자 화면에서 보는 신고 사진. 없으면 빈 값. */
    @Transactional(readOnly = true)
    public Optional<StoredImage> image(long reportId, int position) {
        return jdbc.sql("SELECT mime_type, data FROM error_report_images WHERE report_id=:report AND position=:position")
            .param("report", reportId).param("position", position)
            .query((rs, n) -> new StoredImage(rs.getString("mime_type"), rs.getBytes("data"))).optional();
    }

    private static List<Decoded> decodeImages(List<Image> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        if (raw.size() > MAX_IMAGES) throw ApiException.badRequest("INVALID_IMAGE", "사진은 " + MAX_IMAGES + "장까지 붙일 수 있어요.");
        List<Decoded> images = new ArrayList<>();
        for (Image image : raw) {
            String text = image == null || image.data() == null ? "" : image.data();
            int comma = text.startsWith("data:") ? text.indexOf(',') : -1;
            byte[] data;
            try { data = Base64.getDecoder().decode(text.substring(comma + 1)); }
            catch (IllegalArgumentException e) { throw ApiException.badRequest("INVALID_IMAGE", "사진을 읽지 못했어요. 다른 사진으로 다시 붙여 주세요."); }
            if (data.length == 0 || data.length > MAX_IMAGE_BYTES) throw ApiException.badRequest("INVALID_IMAGE", "사진은 장마다 1.5MB까지예요.");
            String mime = sniff(data);
            if (mime == null) throw ApiException.badRequest("INVALID_IMAGE", "JPEG·PNG·WebP 사진만 붙일 수 있어요.");
            images.add(new Decoded(mime, data));
        }
        return images;
    }

    /** 보낸 사람이 적은 형식 대신 파일 앞부분으로 형식을 정한다. */
    private static String sniff(byte[] d) {
        if (d.length > 3 && (d[0] & 0xff) == 0xFF && (d[1] & 0xff) == 0xD8 && (d[2] & 0xff) == 0xFF) return "image/jpeg";
        if (d.length > 8 && (d[0] & 0xff) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return "image/png";
        if (d.length > 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F' && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') return "image/webp";
        return null;
    }

    private static String sha256(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String cut(String raw, int max) {
        String value = raw == null ? "" : raw.strip();
        return value.length() > max ? value.substring(0, max) : value;
    }
}
