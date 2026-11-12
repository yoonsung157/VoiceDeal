package com.voicedeal.notice;

import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import com.voicedeal.common.AuthenticatedUser;

/** 공지 띠(/api/notice는 로그인 전에도 열림, SecurityConfig)와 관리자 공지(/api/admin/notices, DB 역할 검사). */
@RestController
@Profile("!skeleton")
public class NoticeController {
    private final NoticeService notices;
    public NoticeController(NoticeService notices) { this.notices = notices; }
    public record CreateRequest(UUID requestId, String body, String startsAt, String endsAt) {}
    public record CloseRequest(UUID requestId) {}

    @GetMapping("/api/notice")
    public NoticeService.Current current() { return notices.current(); }

    @GetMapping("/api/admin/notices")
    public List<NoticeService.AdminItem> recent() { return notices.recent(); }
    @PostMapping("/api/admin/notices")
    public NoticeService.Created create(@AuthenticationPrincipal AuthenticatedUser admin, @RequestBody CreateRequest body) {
        return notices.create(admin.id(), body.requestId(), body.body(), body.startsAt(), body.endsAt());
    }
    @PostMapping("/api/admin/notices/{id}/close")
    public NoticeService.Closed close(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable long id, @RequestBody CloseRequest body) {
        return notices.close(admin.id(), id, body.requestId());
    }
}
