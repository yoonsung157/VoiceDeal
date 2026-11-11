package com.voicedeal.admin;

import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.voicedeal.chip.IdleRounds;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

/**
 * 관리자 회원 정지·정지 해제·탈퇴 처리. 정지와 탈퇴는 그 회원의 로그인 세션을 모두 끝낸다(커밋 뒤).
 * 진행 중인 판이나 포커 자리가 있으면 바꾸지 않는다(방치된 판은 먼저 끝낸다). 관리자 계정은 대상이 아니다.
 * 요청 ID로 재전송해도 한 번만 처리되고, 바꾼 내역은 admin_status_audits에 남는다.
 */
@Service
@Profile("!skeleton")
public class MemberStatusService {
    static final String ACTION = "ADMIN_STATUS";
    private static final Set<String> TARGETS = Set.of("ACTIVE", "SUSPENDED", "WITHDRAWN");
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminAccess access;
    private final IdempotentRequests requests;
    private final GameSessionRepository sessions;
    private final IdleRounds idleRounds;
    private final FindByIndexNameSessionRepository<?> loginSessions;

    public MemberStatusService(JdbcClient jdbc, UserRepository users, AdminAccess access, IdempotentRequests requests,
            GameSessionRepository sessions, IdleRounds idleRounds, FindByIndexNameSessionRepository<?> loginSessions) {
        this.jdbc = jdbc; this.users = users; this.access = access; this.requests = requests; this.sessions = sessions;
        this.idleRounds = idleRounds; this.loginSessions = loginSessions;
    }

    public record StatusChange(UUID requestId, long userId, String statusBefore, String statusAfter, String reason) {}

    @Transactional
    public StatusChange change(long adminId, long targetId, UUID requestId, String rawStatus, String rawReason) {
        if (requestId == null || rawStatus == null || !TARGETS.contains(rawStatus))
            throw ApiException.badRequest("INVALID_STATUS", "바꿀 상태를 확인해 주세요.");
        String reason = rawReason == null ? "" : rawReason.strip();
        if (reason.length() < 5 || reason.length() > 300) throw ApiException.badRequest("INVALID_REASON", "사유를 5~300자로 입력해 주세요.");
        if (adminId == targetId) throw ApiException.conflict("SELF_TARGET", "자기 계정의 상태는 바꿀 수 없어요.");
        // 잔액 수정과 같이 관리자·대상을 id 오름차순으로 잠가 교착을 피한다.
        long first = Math.min(adminId, targetId), second = Math.max(adminId, targetId);
        users.lockAccount(first).orElseThrow(MemberStatusService::notFound);
        users.lockAccount(second).orElseThrow(MemberStatusService::notFound);
        access.require(adminId);
        String hash = RequestHash.of(ACTION, "target=" + targetId, "status=" + rawStatus, "reason=" + reason);
        var replay = requests.replay(adminId, requestId, ACTION, hash, StatusChange.class);
        if (replay.isPresent()) return replay.get();

        var target = users.findAccount(targetId).orElseThrow(MemberStatusService::notFound);
        if ("ADMIN".equals(target.role())) throw ApiException.conflict("ADMIN_TARGET", "관리자 계정은 정지하거나 탈퇴시킬 수 없어요.");
        String before = target.status();
        if ("WITHDRAWN".equals(before)) throw ApiException.conflict("ALREADY_WITHDRAWN", "이미 탈퇴한 회원이에요.");
        if (before.equals(rawStatus)) throw ApiException.conflict("UNCHANGED_STATUS", "이미 그 상태예요.");
        if (!"ACTIVE".equals(rawStatus)) {
            idleRounds.closeAll(targetId, target.chipBalance());
            if (sessions.hasUnsettledBet(targetId) || sessions.seatedAtPokerTable(targetId))
                throw ApiException.conflict("GAME_IN_PROGRESS", "진행 중인 게임이 끝나고 포커 자리에서 나온 뒤 다시 시도해 주세요.");
        }

        long action = requests.begin(adminId, requestId, ACTION, hash);
        jdbc.sql("""
            UPDATE users SET status=:status, updated_at=now(),
                suspended_at=CASE WHEN :status='SUSPENDED' THEN now() END,
                withdrawn_at=CASE WHEN :status='WITHDRAWN' THEN now() END
            WHERE id=:id
            """).param("status", rawStatus).param("id", targetId).update();
        jdbc.sql("""
            INSERT INTO admin_status_audits(admin_user_id,target_user_id,action_request_id,status_before,status_after,reason)
            VALUES(:admin,:target,:action,:before,:after,:reason)
            """).param("admin", adminId).param("target", targetId).param("action", action)
            .param("before", before).param("after", rawStatus).param("reason", reason).update();
        if (!"ACTIVE".equals(rawStatus)) {
            users.cancelPendingInvites(targetId);
            endSessionsAfterCommit(targetId);
        }
        var result = new StatusChange(requestId, targetId, before, rawStatus, reason);
        requests.complete(action, result);
        return result;
    }

    /** 세션은 Spring Session이 사용자 id로 색인한다. 상태 변경이 확정된 뒤에만 지운다. */
    private void endSessionsAfterCommit(long userId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                loginSessions.findByPrincipalName(Long.toString(userId)).keySet().forEach(loginSessions::deleteById);
            }
        });
    }

    private static ApiException notFound() {
        return ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다.");
    }
}
