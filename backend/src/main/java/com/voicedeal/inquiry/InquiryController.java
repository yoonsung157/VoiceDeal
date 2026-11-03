package com.voicedeal.inquiry;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import com.voicedeal.admin.AdminService;
import com.voicedeal.common.AuthenticatedUser;
import com.voicedeal.common.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;

/** 회원 문의(/api/inquiries)와 관리자 문의함(/api/admin/inquiries, SecurityConfig가 DB 역할 검사). */
@RestController
@Profile("!skeleton")
public class InquiryController {
    private final InquiryService inquiries;
    private final CurrentUserProvider currentUser;
    public InquiryController(InquiryService inquiries, CurrentUserProvider currentUser) { this.inquiries = inquiries; this.currentUser = currentUser; }
    public record AskRequest(UUID requestId, String title, String body) {}
    public record AnswerRequest(UUID requestId, String answer) {}
    public record IgnoreRequest(UUID requestId, Boolean ignored) {}

    @PostMapping("/api/inquiries")
    public InquiryService.AskResult ask(HttpServletRequest http, @RequestBody AskRequest body) {
        return inquiries.ask(currentUser.requireUserId(http), body.requestId(), body.title(), body.body());
    }
    @GetMapping("/api/inquiries")
    public InquiryService.Mine mine(HttpServletRequest http, @RequestParam(defaultValue = "0") int page) {
        return inquiries.mine(currentUser.requireUserId(http), page);
    }

    @GetMapping("/api/admin/inquiries")
    public AdminService.Page list(@RequestParam(defaultValue = "OPEN") String status, @RequestParam(defaultValue = "0") int page) {
        return inquiries.list(status, page);
    }
    @PostMapping("/api/admin/inquiries/{id}/answer")
    public InquiryService.AnswerResult answer(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable long id, @RequestBody AnswerRequest body) {
        return inquiries.answer(admin.id(), id, body.requestId(), body.answer());
    }
    @PostMapping("/api/admin/inquiries/{id}/ignore")
    public InquiryService.IgnoreResult ignore(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable long id, @RequestBody IgnoreRequest body) {
        return inquiries.ignore(admin.id(), id, body.requestId(), body.ignored());
    }
}
