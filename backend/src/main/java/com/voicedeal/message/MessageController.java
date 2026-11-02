package com.voicedeal.message;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import com.voicedeal.admin.AdminService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.AuthenticatedUser;
import com.voicedeal.common.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;

/** 회원 메시지함(/api/messages)과 관리자 보내기(/api/admin/messages, SecurityConfig가 DB 역할 검사). */
@RestController
@Profile("!skeleton")
public class MessageController {
    private final MessageService messages;
    private final CurrentUserProvider currentUser;
    public MessageController(MessageService messages, CurrentUserProvider currentUser) { this.messages = messages; this.currentUser = currentUser; }
    public record SendRequest(UUID requestId, Long userId, String title, String body, BigDecimal chips) {}
    public record ClaimRequest(UUID requestId) {}
    public record DeleteRequest(String scope) {}

    @PostMapping("/api/admin/messages")
    public MessageService.SendResult send(@AuthenticationPrincipal AuthenticatedUser admin, @RequestBody SendRequest body) {
        return messages.send(admin.id(), new MessageService.SendCommand(body.requestId(), body.userId(), body.title(), body.body(), integer(body.chips())));
    }
    @GetMapping("/api/admin/messages")
    public AdminService.Page sent(@RequestParam(defaultValue = "0") int page) { return messages.sent(page); }

    @GetMapping("/api/messages")
    public MessageService.Inbox inbox(HttpServletRequest http, @RequestParam(defaultValue = "0") int page) {
        return messages.inbox(currentUser.requireUserId(http), page);
    }
    @PostMapping("/api/messages/{id}/read")
    public ResponseEntity<Void> read(HttpServletRequest http, @PathVariable long id) {
        messages.markRead(currentUser.requireUserId(http), id);
        return ResponseEntity.noContent().build();
    }
    @PostMapping("/api/messages/{id}/claim")
    public MessageService.ClaimResult claim(HttpServletRequest http, @PathVariable long id, @RequestBody ClaimRequest body) {
        return messages.claim(currentUser.requireUserId(http), id, body.requestId());
    }

    /** scope가 READ면 읽은 메시지만, ALL이면 전부 지운다. 받지 않은 칩이 붙은 메시지는 남는다. */
    @PostMapping("/api/messages/delete")
    public MessageService.DeleteResult delete(HttpServletRequest http, @RequestBody DeleteRequest body) {
        String scope = body.scope();
        if (!"READ".equals(scope) && !"ALL".equals(scope)) throw ApiException.badRequest("INVALID_SCOPE", "지울 범위를 확인해 주세요.");
        return messages.delete(currentUser.requireUserId(http), "READ".equals(scope));
    }

    private static Long integer(BigDecimal value) {
        try { return value == null ? null : value.longValueExact(); }
        catch (ArithmeticException exception) { throw ApiException.badRequest("INVALID_CHIPS", "칩은 정수로 입력해 주세요."); }
    }
}
