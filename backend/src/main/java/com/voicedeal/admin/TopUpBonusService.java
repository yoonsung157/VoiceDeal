package com.voicedeal.admin;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.voicedeal.chip.ChipService;
import com.voicedeal.chip.ChipTransactionRepository;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.user.UserRepository;

/**
 * 관리자가 회원에게 오늘(한국 시간)만 무료 충전 횟수를 더 준다. 한 번에 1~20번, 여러 번 주면 더해진다.
 * 다음 날 0시에는 기본 4번으로 돌아간다. 요청 ID로 재전송해도 한 번만 더해지고, 내역은 admin_top_up_grants에 남는다.
 */
@Service
@Profile("!skeleton")
public class TopUpBonusService {
    static final String ACTION = "ADMIN_TOP_UP_BONUS";
    public static final int MAX_EXTRA = 20;
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminAccess access;
    private final IdempotentRequests requests;
    private final ChipTransactionRepository transactions;

    public TopUpBonusService(JdbcClient jdbc, UserRepository users, AdminAccess access, IdempotentRequests requests,
            ChipTransactionRepository transactions) {
        this.jdbc = jdbc; this.users = users; this.access = access; this.requests = requests; this.transactions = transactions;
    }

    /** usedToday·limitToday: 이번에 더한 뒤 그 회원의 오늘 무료 충전 쓴 횟수와 한도. */
    public record Grant(UUID requestId, long userId, int extra, int usedToday, int limitToday, String reason) {}

    @Transactional
    public Grant grant(long adminId, long targetId, UUID requestId, Integer extra, String rawReason) {
        if (requestId == null || extra == null || extra < 1 || extra > MAX_EXTRA)
            throw ApiException.badRequest("INVALID_EXTRA", "더 줄 횟수를 1~" + MAX_EXTRA + "번으로 입력해 주세요.");
        String reason = rawReason == null ? "" : rawReason.strip();
        if (reason.length() < 5 || reason.length() > 300) throw ApiException.badRequest("INVALID_REASON", "사유를 5~300자로 입력해 주세요.");
        // 잔액 수정·상태 변경과 같이 관리자·대상을 id 오름차순으로 잠근다. 대상 회원 행을 잠가 충전과 동시에 세어도 어긋나지 않는다.
        long first = Math.min(adminId, targetId), second = Math.max(adminId, targetId);
        users.lockAccount(first).orElseThrow(TopUpBonusService::notFound);
        if (first != second) users.lockAccount(second).orElseThrow(TopUpBonusService::notFound);
        access.require(adminId);
        String hash = RequestHash.of(ACTION, "target=" + targetId, "extra=" + extra, "reason=" + reason);
        var replay = requests.replay(adminId, requestId, ACTION, hash, Grant.class);
        if (replay.isPresent()) return replay.get();

        var target = users.findAccount(targetId).orElseThrow(TopUpBonusService::notFound);
        if ("WITHDRAWN".equals(target.status())) throw ApiException.conflict("ALREADY_WITHDRAWN", "탈퇴한 회원이에요.");

        long action = requests.begin(adminId, requestId, ACTION, hash);
        LocalDate today = LocalDate.now(ChipService.SEOUL);
        jdbc.sql("""
            INSERT INTO admin_top_up_grants(admin_user_id,target_user_id,action_request_id,grant_day,extra,reason)
            VALUES(:admin,:target,:action,:day,:extra,:reason)
            """).param("admin", adminId).param("target", targetId).param("action", action)
            .param("day", today).param("extra", extra).param("reason", reason).update();
        int used = transactions.countTopUpsSince(targetId, ChipService.todayStart());
        int limit = ChipService.TOP_UP_DAILY_LIMIT + transactions.topUpBonusOn(targetId, today);
        var result = new Grant(requestId, targetId, extra, used, limit, reason);
        requests.complete(action, result);
        return result;
    }

    private static ApiException notFound() {
        return ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다.");
    }
}
