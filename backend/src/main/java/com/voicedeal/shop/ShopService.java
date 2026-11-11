package com.voicedeal.shop;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.voicedeal.chip.IdleRounds;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.IdempotentRequests;
import com.voicedeal.common.RequestHash;
import com.voicedeal.game.GameSessionRepository;
import com.voicedeal.user.UserRepository;

/**
 * 상점: 카드 뒷면 무늬·딜러 캐릭터·내 캐릭터(멀티플레이 자리)·닉네임 테두리·닉네임 색깔·테이블 바닥을 칩으로 사서 영구 소장하고 종류마다 하나를 착용한다.
 * 사기는 요청 ID로 재전송해도 한 번만 처리된다. 가격 0인 기본 상품은 모두가 가진 것으로 본다.
 */
@Service
@Profile("!skeleton")
public class ShopService {
    static final String ACTION_BUY = "SHOP_PURCHASE";
    private static final Map<String, String> EQUIP_COLUMNS = Map.of("CARD_BACK", "card_back", "DEALER", "dealer", "AVATAR", "avatar", "NAME_FRAME", "name_frame", "TABLE_FELT", "table_felt", "NAME_COLOR", "name_color");
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final IdempotentRequests requests;
    private final GameSessionRepository sessions;
    private final IdleRounds idleRounds;

    public ShopService(JdbcClient jdbc, UserRepository users, IdempotentRequests requests, GameSessionRepository sessions, IdleRounds idleRounds) {
        this.jdbc = jdbc; this.users = users; this.requests = requests; this.sessions = sessions; this.idleRounds = idleRounds;
    }

    public record Item(String id, String kind, String name, long price, boolean owned) {}
    public record Shop(List<Item> items, String cardBack, String dealer, String avatar, String nameFrame, String nameColor, String tableFelt, long balance) {}
    public record BuyResult(UUID requestId, String itemId, long price, long balanceAfter) {}

    @Transactional(readOnly = true)
    public Shop view(long userId) {
        var me = jdbc.sql("SELECT card_back, dealer, avatar, name_frame, name_color, table_felt, chip_balance FROM users WHERE id=:user").param("user", userId).query().listOfRows()
            .stream().findFirst().orElseThrow(ShopService::userNotFound);
        List<Item> items = jdbc.sql("""
            SELECT s.id, s.kind, s.name, s.price, (s.price = 0 OR u.item_id IS NOT NULL) AS owned
            FROM shop_items s LEFT JOIN user_items u ON u.item_id=s.id AND u.user_id=:user
            ORDER BY s.kind, s.sort_order
            """).param("user", userId)
            .query((rs, n) -> new Item(rs.getString("id"), rs.getString("kind"), rs.getString("name"), rs.getLong("price"), rs.getBoolean("owned"))).list();
        return new Shop(items, (String) me.get("card_back"), (String) me.get("dealer"), (String) me.get("avatar"), (String) me.get("name_frame"), (String) me.get("name_color"), (String) me.get("table_felt"), ((Number) me.get("chip_balance")).longValue());
    }

    /**
     * 칩을 내고 상품을 갖는다. 잔액 수정·메시지 칩 받기와 같은 이유로 진행 중인 게임·포커 착석 중에는 사지 않는다.
     * 회원 잔액 행을 먼저 잠가 같은 상품을 두 번 사지 못하게 한다.
     */
    @Transactional
    public BuyResult buy(long userId, String itemId, UUID requestId) {
        if (requestId == null) throw ApiException.badRequest("INVALID_REQUEST", "requestId가 필요합니다.");
        long balance = users.lockBalance(userId).orElseThrow(ShopService::userNotFound);
        String hash = RequestHash.of(ACTION_BUY, "item=" + itemId);
        var replay = requests.replay(userId, requestId, ACTION_BUY, hash, BuyResult.class);
        if (replay.isPresent()) return replay.get();
        var item = jdbc.sql("SELECT name, price FROM shop_items WHERE id=:id").param("id", itemId).query().listOfRows().stream().findFirst()
            .orElseThrow(ShopService::itemNotFound);
        long price = ((Number) item.get("price")).longValue();
        boolean owned = price == 0 || jdbc.sql("SELECT count(*) FROM user_items WHERE user_id=:user AND item_id=:item")
            .param("user", userId).param("item", itemId).query(Long.class).single() > 0;
        if (owned) throw ApiException.conflict("ALREADY_OWNED", "이미 가진 상품이에요.");
        balance = idleRounds.closeAll(userId, balance);
        if (sessions.hasUnsettledBet(userId) || sessions.seatedAtPokerTable(userId))
            throw ApiException.conflict("GAME_IN_PROGRESS", "진행 중인 게임을 끝내고 포커 자리에서 나온 뒤 사 주세요.");
        if (balance < price) throw ApiException.conflict("INSUFFICIENT_BALANCE", "잔액이 부족합니다.");
        long after = balance - price;
        long action = requests.begin(userId, requestId, ACTION_BUY, hash);
        users.updateBalance(userId, after);
        long transaction = jdbc.sql("""
            INSERT INTO chip_transactions(user_id,action_request_id,type,amount,balance_after)
            VALUES(:user,:action,'SHOP_PURCHASE',:amount,:balance) RETURNING id
            """).param("user", userId).param("action", action).param("amount", -price).param("balance", after).query(Long.class).single();
        jdbc.sql("INSERT INTO user_items(user_id,item_id,action_request_id,transaction_id) VALUES(:user,:item,:action,:transaction)")
            .param("user", userId).param("item", itemId).param("action", action).param("transaction", transaction).update();
        var result = new BuyResult(requestId, itemId, price, after);
        requests.complete(action, result);
        return result;
    }

    /** 가진 상품만 착용한다. 같은 상품을 다시 착용해도 성공으로 본다. */
    @Transactional
    public Shop equip(long userId, String itemId) {
        users.lockAccount(userId).orElseThrow(ShopService::userNotFound);
        var item = jdbc.sql("""
            SELECT s.kind, (s.price = 0 OR u.item_id IS NOT NULL) AS owned
            FROM shop_items s LEFT JOIN user_items u ON u.item_id=s.id AND u.user_id=:user WHERE s.id=:id
            """).param("user", userId).param("id", itemId).query().listOfRows().stream().findFirst().orElseThrow(ShopService::itemNotFound);
        if (!Boolean.TRUE.equals(item.get("owned"))) throw ApiException.conflict("NOT_OWNED", "먼저 상품을 사 주세요.");
        // 열 이름은 고정 목록에서만 고른다.
        String column = EQUIP_COLUMNS.get((String) item.get("kind"));
        jdbc.sql("UPDATE users SET " + column + "=:item, updated_at=now() WHERE id=:user").param("item", itemId).param("user", userId).update();
        return view(userId);
    }

    private static ApiException userNotFound() { return ApiException.notFound("USER_NOT_FOUND", "회원을 찾을 수 없습니다."); }
    private static ApiException itemNotFound() { return ApiException.notFound("ITEM_NOT_FOUND", "상품을 찾을 수 없습니다."); }
}
