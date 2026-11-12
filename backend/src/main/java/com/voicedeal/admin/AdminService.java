package com.voicedeal.admin;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import com.voicedeal.chip.ChipService;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

@Service
@Profile("!skeleton")
public class AdminService {
    public static final long MAX_BALANCE = 1_000_000_000_000L;
    private static final int PAGE_SIZE = 25;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminAccess access;
    private final IdempotentRequests requests;
    private final GameSessionRepository sessions;

    public AdminService(JdbcClient jdbc, UserRepository users, AdminAccess access, IdempotentRequests requests, GameSessionRepository sessions) {
        this.jdbc = jdbc; this.users = users; this.access = access; this.requests = requests; this.sessions = sessions;
    }
    public record Page(List<Map<String, Object>> items, long total, int page, int pageSize) {}
    public record BalanceChange(UUID requestId, long userId, long balanceBefore, long balanceAfter, long delta, String reason) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> dashboard() {
        var start = LocalDate.now(SEOUL).atStartOfDay(SEOUL).toOffsetDateTime();
        var end = start.plusDays(1);
        Map<String, Object> members = jdbc.sql("""
            SELECT count(*) AS total_users, count(*) FILTER (WHERE created_at >= :start AND created_at < :end) AS new_users,
                count(*) FILTER (WHERE status='ACTIVE') AS active_users,
                coalesce(sum(chip_balance),0) AS total_chips FROM users
            """).param("start", start).param("end", end).query().singleRow();
        var games = jdbc.sql("""
            SELECT s.game_type, count(*) FILTER (WHERE r.started_at >= :start AND r.started_at < :end) AS today_rounds,
                count(*) FILTER (WHERE r.status='IN_PROGRESS') AS in_progress
            FROM game_rounds r JOIN game_sessions s ON s.id=r.session_id GROUP BY s.game_type
            """).param("start", start).param("end", end).query().listOfRows();
        long rooms = jdbc.sql("SELECT count(*) FROM seven_poker_rooms p JOIN game_sessions s ON s.id=p.session_id WHERE s.status='OPEN'")
            .query(Long.class).single();
        long inquiries = jdbc.sql("SELECT count(*) FROM inquiries WHERE answer IS NULL AND ignored_at IS NULL").query(Long.class).single();
        long errorReports = jdbc.sql("SELECT count(*) FROM error_reports WHERE resolved_at IS NULL").query(Long.class).single();
        return Map.of("date", LocalDate.now(SEOUL).toString(), "timezone", "Asia/Seoul", "members", members, "games", games, "openRooms", rooms,
            "openInquiries", inquiries, "openErrorReports", errorReports);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page members(String search, int page) {
        validatePage(page);
        String term = search == null ? "" : search.strip();
        if (term.length() > 50) throw ApiException.badRequest("INVALID_SEARCH", "검색어는 50자 이내로 입력해 주세요.");
        // 탈퇴한 회원은 목록에서 뺀다(2026-11-03 사용자 지시). 기록·상세 조회(회원 번호)는 그대로 된다.
        String where = " FROM users WHERE status <> 'WITHDRAWN' AND position(lower(:term) in lower(coalesce(login_id,'') || ' ' || nickname)) > 0";
        long count = jdbc.sql("SELECT count(*)" + where).param("term", term).query(Long.class).single();
        var rows = jdbc.sql("SELECT id, login_id, nickname, chip_balance, status, role, created_at::text AS created_at" + where + " ORDER BY id DESC LIMIT :limit OFFSET :offset")
            .param("term", term).param("limit", PAGE_SIZE).param("offset", (long)page * PAGE_SIZE).query().listOfRows();
        return new Page(rows, count, page, PAGE_SIZE);
    }
    public Map<String, Object> member(long id) {
        // 마지막 상태 변경(정지·해제·탈퇴 처리)의 사유와 관리자, 오늘 무료 충전 쓴 횟수·한도도 함께 보여 준다.
        return jdbc.sql("""
            SELECT u.id, u.login_id, u.nickname, u.chip_balance, u.status, u.role, u.created_at::text AS created_at,
                u.suspended_at::text AS suspended_at, u.withdrawn_at::text AS withdrawn_at,
                a.reason AS status_reason, a.created_at::text AS status_changed_at, admin.login_id AS status_admin_login_id,
                (SELECT count(*) FROM chip_transactions t WHERE t.user_id=u.id AND t.type='TOP_UP' AND t.created_at >= :since) AS top_up_used_today,
                :base + (SELECT coalesce(sum(g.extra),0) FROM admin_top_up_grants g WHERE g.target_user_id=u.id AND g.grant_day=:day) AS top_up_limit_today
            FROM users u
            LEFT JOIN LATERAL (SELECT * FROM admin_status_audits WHERE target_user_id=u.id ORDER BY id DESC LIMIT 1) a ON true
            LEFT JOIN users admin ON admin.id=a.admin_user_id
            WHERE u.id=:id
            """)
            .param("id", id).param("since", ChipService.todayStart()).param("base", ChipService.TOP_UP_DAILY_LIMIT)
            .param("day", LocalDate.now(ChipService.SEOUL)).query().listOfRows().stream().findFirst().orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
    }

    /** 카드 원본·서버 상태 JSON·비밀번호·세션은 어느 조회에도 포함하지 않는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page history(boolean chips, Long userId, String game, LocalDate from, LocalDate to, int page) {
        validatePage(page);
        if (userId != null && userId <= 0) throw ApiException.badRequest("INVALID_USER", "회원 번호를 확인해 주세요.");
        String gameType = game == null ? "" : game;
        if (!List.of("", "BACCARAT", "BLACKJACK", "SEVEN_POKER", "SLOT", "ROULETTE", "SIC_BO", "VIDEO_POKER", "DRAGON_TIGER", "RACCOON_HUNT", "ULTIMATE_HOLDEM", "HOLDEM", "HILO", "CRASH", "RACCOON_RACE", "BACCARAT_SQUEEZE", "DRAGON_TIGER_SQUEEZE").contains(gameType)) throw ApiException.badRequest("INVALID_GAME", "게임 종류를 확인해 주세요.");
        LocalDate first = from == null ? LocalDate.of(2000,1,1) : from;
        LocalDate last = to == null ? LocalDate.now(SEOUL) : to;
        if (first.isAfter(last) || first.getYear() < 2000 || last.getYear() > 2100) throw ApiException.badRequest("INVALID_PERIOD", "조회 기간을 확인해 주세요.");
        OffsetDateTime start = first.atStartOfDay(SEOUL).toOffsetDateTime();
        OffsetDateTime end = last.plusDays(1).atStartOfDay(SEOUL).toOffsetDateTime();
        String join = chips ? """
            FROM chip_transactions t JOIN users u ON u.id=t.user_id
            LEFT JOIN bets b ON b.id=t.bet_id LEFT JOIN game_rounds r ON r.id=b.round_id
            LEFT JOIN game_sessions s ON s.id=r.session_id
            LEFT JOIN admin_balance_audits a ON a.chip_transaction_id=t.id
            LEFT JOIN user_messages um ON um.claim_transaction_id=t.id
            LEFT JOIN admin_messages am ON am.id=um.message_id
            LEFT JOIN users actor ON actor.id=coalesce(a.admin_user_id, am.admin_user_id)
            LEFT JOIN user_items ui ON ui.transaction_id=t.id LEFT JOIN shop_items si ON si.id=ui.item_id
            """ : """
            FROM bets b JOIN session_players sp ON sp.id=b.session_player_id JOIN users u ON u.id=sp.user_id
            JOIN game_rounds r ON r.id=b.round_id JOIN game_sessions s ON s.id=r.session_id
            LEFT JOIN roulette_results rr ON rr.round_id=b.round_id
            LEFT JOIN crash_bets cb ON cb.bet_id=b.id
            """;
        String stamp = chips ? "t.created_at" : "b.created_at";
        String where = " WHERE " + stamp + ">=:start AND " + stamp + "<:end"
            + (userId != null ? " AND u.id=:userId" : "") + (!gameType.isEmpty() ? " AND s.game_type=:game" : "");
        var params = new java.util.HashMap<String, Object>();
        params.put("start", start); params.put("end", end);
        if (userId != null) params.put("userId", userId);
        if (!gameType.isEmpty()) params.put("game", gameType);
        long total = jdbc.sql("SELECT count(*) " + join + where).params(params).query(Long.class).single();
        String columns = chips ? """
            t.id, u.id AS user_id, u.login_id, t.type, t.amount, t.balance_after,
            t.created_at::text AS created_at, b.round_id, s.game_type,
            a.balance_before, coalesce(a.reason, am.title, si.name) AS reason, coalesce(a.admin_user_id, am.admin_user_id) AS admin_user_id, actor.login_id AS admin_login_id
            """ : """
            b.id, u.id AS user_id, u.login_id, b.round_id, s.game_type, b.target, b.stake_amount,
            b.payout_amount, b.status, b.outcome, b.created_at::text AS created_at,
            -- 그때 당시 잔액: 이 베팅의 마지막 칩 거래 직후 잔액(이기면 지급 뒤, 지면 차감 뒤, 진행 중이면 지금까지). user_id 조건으로 사용자별 거래 인덱스를 탄다.
            (SELECT ct.balance_after FROM chip_transactions ct WHERE ct.user_id=u.id AND ct.bet_id=b.id ORDER BY ct.id DESC LIMIT 1) AS balance_at_time,
            (SELECT string_agg((x->>'spot') || ':' || (x->>'amount'), ',' ORDER BY n) FROM jsonb_array_elements(rr.bets) WITH ORDINALITY AS e(x, n)) AS roulette_spots,
            cb.cashout::text AS crash_cashout
            """;
        params.put("limit", PAGE_SIZE); params.put("offset", (long)page * PAGE_SIZE);
        String order = chips ? "t.id" : "b.id";
        var rows = jdbc.sql("SELECT " + columns + join + where + " ORDER BY " + order + " DESC LIMIT :limit OFFSET :offset")
            .params(params).query().listOfRows();
        return new Page(rows, total, page, PAGE_SIZE);
    }

    /**
     * 절대 잔액을 설정하되 조회 당시 잔액을 함께 검증한다. 게임 진행·포커 착석 중에는 수정하지 않는다.
     * 관리자와 대상 사용자를 id 오름차순으로 잠가 관리자 간 반대 방향 수정도 교착시키지 않는다.
     * 원장·감사·요청 결과·잔액은 함께 커밋된다. 응답 유실은 동일 요청 ID로 안전하게 재전송한다.
     */
    @Transactional
    public BalanceChange changeBalance(long adminId, long targetId, UUID requestId, Long expectedBalance, Long balance, String rawReason) {
        if (requestId == null || expectedBalance == null || balance == null || expectedBalance < 0 || balance < 0 || balance > MAX_BALANCE)
            throw ApiException.badRequest("INVALID_BALANCE", "잔액은 0~1,000,000,000,000 사이의 정수여야 합니다.");
        String reason = rawReason == null ? "" : rawReason.strip();
        if (reason.length() < 5 || reason.length() > 300) throw ApiException.badRequest("INVALID_REASON", "변경 사유를 5~300자로 입력해 주세요.");
        long first = Math.min(adminId, targetId), second = Math.max(adminId, targetId);
        users.lockAccount(first).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        if (first != second) users.lockAccount(second).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
        access.require(adminId);
        // 회원 상태 변경처럼 자기 계정은 대상이 아니다. 관리자가 자기 칩을 만들어 멀티 게임에 쓰지 못하게 한다(2026-11-11 점검 ⑪).
        if (adminId == targetId) throw ApiException.conflict("SELF_TARGET", "자기 계정의 잔액은 바꿀 수 없어요.");
        String hash = RequestHash.of("ADMIN_BALANCE", "target=" + targetId, "expected=" + expectedBalance, "balance=" + balance, "reason=" + reason);
        var replay = requests.replay(adminId, requestId, "ADMIN_BALANCE", hash, BalanceChange.class);
        if (replay.isPresent()) return replay.get();
        var target = users.findAccount(targetId).orElseThrow();
        if (!target.isActive()) throw ApiException.conflict("ACCOUNT_INACTIVE", "정지했거나 탈퇴한 회원의 잔액은 수정할 수 없습니다.");
        if (target.chipBalance() != expectedBalance) throw ApiException.conflict("STALE_BALANCE", "잔액이 변경됐습니다. 새로 조회한 뒤 다시 확인해 주세요.");
        if (balance == target.chipBalance()) throw ApiException.badRequest("UNCHANGED_BALANCE", "현재와 다른 잔액을 입력해 주세요.");
        if (sessions.hasUnsettledBet(targetId) || sessions.seatedAtPokerTable(targetId))
            throw ApiException.conflict("GAME_IN_PROGRESS", "진행 중인 게임을 끝내고 포커 자리에서 나온 뒤 수정해 주세요.");
        long action = requests.begin(adminId, requestId, "ADMIN_BALANCE", hash);
        long delta = Math.subtractExact(balance, target.chipBalance());
        users.updateBalance(targetId, balance);
        long transaction = jdbc.sql("""
            INSERT INTO chip_transactions(user_id,action_request_id,type,amount,balance_after)
            VALUES(:user,:action,'ADMIN_ADJUSTMENT',:delta,:balance) RETURNING id
            """).param("user", targetId).param("action", action).param("delta", delta).param("balance", balance).query(Long.class).single();
        jdbc.sql("""
            INSERT INTO admin_balance_audits(admin_user_id,target_user_id,action_request_id,chip_transaction_id,balance_before,balance_after,reason)
            VALUES(:admin,:target,:action,:transaction,:before,:after,:reason)
            """).param("admin",adminId).param("target",targetId).param("action",action).param("transaction",transaction)
            .param("before",target.chipBalance()).param("after",balance).param("reason",reason).update();
        var result = new BalanceChange(requestId, targetId, target.chipBalance(), balance, delta, reason);
        requests.complete(action, result);
        return result;
    }
    private void validatePage(int page) {
        if (page < 0 || page > 10000) throw ApiException.badRequest("INVALID_PAGE", "페이지 번호를 확인해 주세요.");
    }
}
