package com.voicedeal.admin;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.math.BigDecimal;
import com.voicedeal.common.ApiException;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import com.voicedeal.common.AuthenticatedUser;

/** /api/admin 전체는 SecurityConfig에서 DB 역할 검사. 변경 요청에는 기존 CSRF 보호도 적용된다. */
@RestController
@Profile("!skeleton")
@RequestMapping("/api/admin")
public class AdminController {
    private final AdminService service;
    private final AdminBackupStatus backup;
    private final MemberStatusService memberStatus;
    private final AdminServerStatus server;
    private final TopUpBonusService topUpBonus;
    private final AdminDatabaseStatus database;
    public AdminController(AdminService service, AdminBackupStatus backup, MemberStatusService memberStatus, AdminServerStatus server,
            TopUpBonusService topUpBonus, AdminDatabaseStatus database) {
        this.service = service; this.backup = backup; this.memberStatus = memberStatus; this.server = server; this.topUpBonus = topUpBonus;
        this.database = database;
    }
    public record ChangeRequest(UUID requestId, BigDecimal expectedBalance, BigDecimal balance, String reason) {}
    public record StatusRequest(UUID requestId, String status, String reason) {}
    public record TopUpBonusRequest(UUID requestId, Integer extra, String reason) {}
    @GetMapping("/dashboard")
    public Map<String, Object> dashboard() {
        // 서버 밖 백업 결과와 서버 상태는 DB가 아니라 서버 파일·JVM에서 읽는다(AdminBackupStatus, AdminServerStatus).
        Map<String, Object> body = new HashMap<>(service.dashboard());
        body.put("offsiteBackup", backup.read());
        body.put("server", server.read());
        body.put("database", database.read());
        return body;
    }
    @GetMapping("/users")
    public AdminService.Page users(@RequestParam(defaultValue="") String search, @RequestParam(defaultValue="0") int page) { return service.members(search,page); }
    @GetMapping("/users/{id}")
    public Map<String,Object> member(@PathVariable long id) { return service.member(id); }
    @PostMapping("/users/{id}/balance")
    public AdminService.BalanceChange balance(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable long id, @RequestBody ChangeRequest body) {
        return service.changeBalance(admin.id(), id, body.requestId(), integer(body.expectedBalance()), integer(body.balance()), body.reason());
    }
    /** 정지(SUSPENDED)·정지 해제(ACTIVE)·탈퇴 처리(WITHDRAWN). */
    @PostMapping("/users/{id}/status")
    public MemberStatusService.StatusChange status(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable long id, @RequestBody StatusRequest body) {
        return memberStatus.change(admin.id(), id, body.requestId(), body.status(), body.reason());
    }
    /** 그 회원에게 오늘(한국 시간)만 무료 충전 횟수를 더 준다. */
    @PostMapping("/users/{id}/top-up-bonus")
    public TopUpBonusService.Grant topUpBonus(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable long id, @RequestBody TopUpBonusRequest body) {
        return topUpBonus.grant(admin.id(), id, body.requestId(), body.extra(), body.reason());
    }
    private static Long integer(BigDecimal value) {
        try { return value == null ? null : value.longValueExact(); }
        catch (ArithmeticException exception) { throw ApiException.badRequest("INVALID_BALANCE", "잔액은 정수로 입력해 주세요."); }
    }
    @GetMapping({"/transactions", "/games"})
    public AdminService.Page history(jakarta.servlet.http.HttpServletRequest request, @RequestParam(required=false) Long userId,
        @RequestParam(defaultValue="") String game, @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(defaultValue="0") int page) {
        return service.history(request.getRequestURI().endsWith("/transactions"), userId, game, from, to, page);
    }
}
