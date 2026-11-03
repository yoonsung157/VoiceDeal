package com.voicedeal.report;

import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import com.voicedeal.admin.AdminService;
import com.voicedeal.common.AuthenticatedUser;
import com.voicedeal.common.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;

/** 회원 오류 신고(/api/error-reports)와 관리자 오류 신고함(/api/admin/error-reports, SecurityConfig가 DB 역할 검사). */
@RestController
@Profile("!skeleton")
public class ErrorReportController {
    private final ErrorReportService reports;
    private final CurrentUserProvider currentUser;
    public ErrorReportController(ErrorReportService reports, CurrentUserProvider currentUser) { this.reports = reports; this.currentUser = currentUser; }
    public record ReportRequest(UUID requestId, String message, String route, String userAgent, String appVersion, List<String> clientErrors,
        List<ErrorReportService.Image> images) {}
    public record ResolveRequest(UUID requestId, Boolean resolved) {}

    @PostMapping("/api/error-reports")
    public ErrorReportService.ReportResult report(HttpServletRequest http, @RequestBody ReportRequest body) {
        // 브라우저가 보낸 값이 비었으면 요청 머리글의 User-Agent를 쓴다.
        String agent = body.userAgent() == null || body.userAgent().isBlank() ? http.getHeader("User-Agent") : body.userAgent();
        return reports.report(currentUser.requireUserId(http), body.requestId(),
            new ErrorReportService.Report(body.message(), body.route(), agent, body.appVersion(), body.clientErrors(), body.images()));
    }
    @GetMapping("/api/admin/error-reports")
    public AdminService.Page list(@RequestParam(defaultValue = "OPEN") String status, @RequestParam(defaultValue = "0") int page) {
        return reports.list(status, page);
    }
    /** 신고 사진(1~3번째). 관리자만 볼 수 있고 브라우저 캐시는 그 사람에게만 둔다. */
    @GetMapping("/api/admin/error-reports/{id}/images/{position}")
    public ResponseEntity<byte[]> image(@PathVariable long id, @PathVariable int position) {
        return reports.image(id, position)
            .map(image -> ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mimeType()))
                .cacheControl(CacheControl.noStore()).header("Content-Disposition", "inline").body(image.data()))
            .orElse(ResponseEntity.notFound().build());
    }
    @PostMapping("/api/admin/error-reports/{id}/resolve")
    public ErrorReportService.ResolveResult resolve(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable long id, @RequestBody ResolveRequest body) {
        return reports.resolve(admin.id(), id, body.requestId(), body.resolved());
    }
}
