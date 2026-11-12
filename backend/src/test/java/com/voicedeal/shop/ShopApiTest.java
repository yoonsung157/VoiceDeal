package com.voicedeal.shop;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class ShopApiTest extends PostgresIntegrationTest {
    record Actor(long id, ApiClient client) {}
    Actor actor() throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"상점시험\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        return new Actor(id,client);
    }
    String buy(UUID request) { return "{\"requestId\":\""+request+"\"}"; }
    String equip(String item) { return "{\"itemId\":\""+item+"\"}"; }
    long balance(long id) { return jdbc.sql("SELECT chip_balance FROM users WHERE id=:id").param("id",id).query(Long.class).single(); }

    @Test void anonymousCannotUseShopAndDefaultsAreOwnedAndEquipped() throws Exception {
        newClient().get("/api/shop").andExpect(status().isUnauthorized());
        var user = actor();
        user.client.get("/api/shop").andExpect(status().isOk()).andExpect(jsonPath("$.cardBack").value("BACK_RACCOON"))
            .andExpect(jsonPath("$.dealer").value("DEALER_CLASSIC")).andExpect(jsonPath("$.balance").value(10000))
            .andExpect(jsonPath("$.items[?(@.id=='BACK_RACCOON')].owned").value(true))
            .andExpect(jsonPath("$.items[?(@.id=='BACK_NEON')].owned").value(false))
            .andExpect(jsonPath("$.items[?(@.id=='DEALER_PENGUIN')].price").value(65000))
            .andExpect(jsonPath("$.items[?(@.id=='DEALER_MONKEY')].price").value(100000))
            .andExpect(jsonPath("$.items[?(@.id=='DEALER_MONKEY')].kind").value("DEALER"))
            .andExpect(jsonPath("$.items[?(@.id=='AVATAR_MONKEY_DEALER')]").isEmpty())
            .andExpect(jsonPath("$.items[?(@.id=='BACK_GOLD')].price").value(40000));
        user.client.get("/api/me").andExpect(jsonPath("$.cardBack").value("BACK_RACCOON")).andExpect(jsonPath("$.dealer").value("DEALER_CLASSIC"));
        user.client.post("/api/shop/BACK_RACCOON/buy", buy(UUID.randomUUID())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_OWNED"));
    }

    @Test void buyingIsIdempotentChargesOnceAndThenEquips() throws Exception {
        var user = actor(); UUID key = UUID.randomUUID();
        jdbc.sql("UPDATE users SET chip_balance=37000 WHERE id=:id").param("id",user.id).update();
        user.client.post("/api/shop/equip", equip("BACK_NEON")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_OWNED"));
        user.client.post("/api/shop/BACK_NEON/buy", buy(key)).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(7000));
        user.client.post("/api/shop/BACK_NEON/buy", buy(key)).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(7000));
        user.client.post("/api/shop/BACK_NEON/buy", buy(UUID.randomUUID())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_OWNED"));
        assertThat(balance(user.id)).isEqualTo(7000);
        var ledger = jdbc.sql("SELECT type, amount, balance_after FROM chip_transactions WHERE user_id=:id ORDER BY id DESC LIMIT 1").param("id",user.id).query().singleRow();
        assertThat(ledger).containsEntry("type","SHOP_PURCHASE").containsEntry("amount",-30000L).containsEntry("balance_after",7000L);

        user.client.post("/api/shop/equip", equip("BACK_NEON")).andExpect(status().isOk()).andExpect(jsonPath("$.cardBack").value("BACK_NEON"));
        user.client.post("/api/shop/equip", equip("BACK_NEON")).andExpect(status().isOk());
        user.client.get("/api/me").andExpect(jsonPath("$.cardBack").value("BACK_NEON")).andExpect(jsonPath("$.dealer").value("DEALER_CLASSIC"));
        user.client.post("/api/shop/equip", equip("BACK_RACCOON")).andExpect(status().isOk()).andExpect(jsonPath("$.cardBack").value("BACK_RACCOON"));
        user.client.post("/api/shop/equip", equip("NOPE")).andExpect(status().isNotFound());
        user.client.post("/api/shop/NOPE/buy", buy(UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test void avatarIsBoughtEquippedAndShownAtMultiplayerSeat() throws Exception {
        var user = actor();
        user.client.get("/api/shop").andExpect(jsonPath("$.avatar").value("AVATAR_BEGGAR"))
            .andExpect(jsonPath("$.items[?(@.id=='AVATAR_BEGGAR')].owned").value(true))
            .andExpect(jsonPath("$.items[?(@.id=='AVATAR_HOODIE')].price").value(100000))
            .andExpect(jsonPath("$.items[?(@.id=='AVATAR_KING')].price").value(250000))
            .andExpect(jsonPath("$.items[?(@.id=='AVATAR_MONKEY_BEGGAR')].price").value(65000))
            .andExpect(jsonPath("$.items[?(@.id=='AVATAR_MONKEY_HOODIE')].price").value(100000))
            .andExpect(jsonPath("$.items[?(@.id=='AVATAR_MONKEY_KING')].price").value(250000))
            .andExpect(jsonPath("$.items[?(@.id=='AVATAR_MONKEY_BEGGAR')].owned").value(false));
        user.client.post("/api/shop/AVATAR_HOODIE/buy", buy(UUID.randomUUID())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
        jdbc.sql("UPDATE users SET chip_balance=110000 WHERE id=:id").param("id",user.id).update();
        user.client.post("/api/shop/AVATAR_HOODIE/buy", buy(UUID.randomUUID())).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(10000));
        user.client.post("/api/shop/equip", equip("AVATAR_KING")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_OWNED"));
        user.client.post("/api/shop/equip", equip("AVATAR_HOODIE")).andExpect(status().isOk()).andExpect(jsonPath("$.avatar").value("AVATAR_HOODIE"))
            .andExpect(jsonPath("$.cardBack").value("BACK_RACCOON")).andExpect(jsonPath("$.dealer").value("DEALER_CLASSIC"));

        user.client.post("/api/seven-poker/rooms", "{\"requestId\":\""+UUID.randomUUID()+"\",\"name\":\"캐릭터 시험방\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.seats[0].avatar").value("AVATAR_HOODIE"));
    }

    @Test void tableFeltIsBoughtAndEquippedForMyScreenOnly() throws Exception {
        var user = actor();
        user.client.get("/api/shop").andExpect(jsonPath("$.tableFelt").value("FELT_NEON"))
            .andExpect(jsonPath("$.items[?(@.id=='FELT_NEON')].owned").value(true))
            .andExpect(jsonPath("$.items[?(@.id=='FELT_GREEN')].price").value(30000))
            .andExpect(jsonPath("$.items[?(@.id=='FELT_PURPLE')].price").value(30000))
            .andExpect(jsonPath("$.items[?(@.id=='FELT_VELVET')].price").value(40000))
            .andExpect(jsonPath("$.items[?(@.id=='FELT_MIDNIGHT')].price").value(40000))
            .andExpect(jsonPath("$.items[?(@.id=='FELT_MARBLE')].price").value(65000));
        jdbc.sql("UPDATE users SET chip_balance=75000 WHERE id=:id").param("id",user.id).update();
        user.client.post("/api/shop/FELT_MARBLE/buy", buy(UUID.randomUUID())).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(10000));
        user.client.post("/api/shop/equip", equip("FELT_GREEN")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_OWNED"));
        user.client.post("/api/shop/equip", equip("FELT_MARBLE")).andExpect(status().isOk()).andExpect(jsonPath("$.tableFelt").value("FELT_MARBLE"))
            .andExpect(jsonPath("$.cardBack").value("BACK_RACCOON")).andExpect(jsonPath("$.nameFrame").value("FRAME_NONE"));
        user.client.get("/api/me").andExpect(jsonPath("$.tableFelt").value("FELT_MARBLE"));
        user.client.post("/api/shop/equip", equip("FELT_NEON")).andExpect(status().isOk()).andExpect(jsonPath("$.tableFelt").value("FELT_NEON"));
    }

    @Test void nameColorIsBoughtEquippedAndShownToOthers() throws Exception {
        var user = actor();
        user.client.get("/api/shop").andExpect(jsonPath("$.nameColor").value("COLOR_NONE"))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_NONE')].owned").value(true))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_CYAN')].price").value(30000))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_LIME')].price").value(30000))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_PINK')].price").value(40000))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_GOLD')].price").value(65000))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_RAINBOW')].price").value(125000));
        jdbc.sql("UPDATE users SET chip_balance=75000 WHERE id=:id").param("id",user.id).update();
        user.client.post("/api/shop/COLOR_GOLD/buy", buy(UUID.randomUUID())).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(10000));
        user.client.post("/api/shop/equip", equip("COLOR_PINK")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_OWNED"));
        user.client.post("/api/shop/equip", equip("COLOR_GOLD")).andExpect(status().isOk()).andExpect(jsonPath("$.nameColor").value("COLOR_GOLD"))
            .andExpect(jsonPath("$.nameFrame").value("FRAME_NONE"));

        user.client.get("/api/me").andExpect(jsonPath("$.nameColor").value("COLOR_GOLD"));
        user.client.post("/api/chat", "{\"channel\":\"baccarat\",\"body\":\"색깔\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.nameColor").value("COLOR_GOLD"));
        actor().client.get("/api/chat?channel=baccarat").andExpect(jsonPath("$.messages[-1].nameColor").value("COLOR_GOLD"));
        user.client.post("/api/seven-poker/rooms", "{\"requestId\":\""+UUID.randomUUID()+"\",\"name\":\"색깔 시험방\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.seats[0].nameColor").value("COLOR_GOLD"));
    }

    @Test void lavenderStylesAreSoldBeforeRainbowAndCanBeEquipped() throws Exception {
        var user = actor();
        user.client.get("/api/shop")
            .andExpect(jsonPath("$.items[?(@.id=='FRAME_LAVENDER')].price").value(40000))
            .andExpect(jsonPath("$.items[?(@.id=='FRAME_PERIWINKLE')].price").value(65000))
            .andExpect(jsonPath("$.items[?(@.id=='FRAME_TWILIGHT')].price").value(100000))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_LAVENDER')].price").value(30000))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_PERIWINKLE')].price").value(30000))
            .andExpect(jsonPath("$.items[?(@.id=='COLOR_TWILIGHT')].price").value(65000))
            .andExpect(jsonPath("$.items[?(@.kind=='NAME_FRAME')].id").value(org.hamcrest.Matchers.contains(
                "FRAME_NONE", "FRAME_SILVER", "FRAME_GOLD", "FRAME_NEON", "FRAME_LAVENDER", "FRAME_PERIWINKLE", "FRAME_TWILIGHT", "FRAME_RAINBOW")))
            .andExpect(jsonPath("$.items[?(@.kind=='NAME_COLOR')].id").value(org.hamcrest.Matchers.contains(
                "COLOR_NONE", "COLOR_CYAN", "COLOR_LIME", "COLOR_PINK", "COLOR_GOLD", "COLOR_LAVENDER", "COLOR_PERIWINKLE", "COLOR_TWILIGHT", "COLOR_RAINBOW")));
        jdbc.sql("UPDATE users SET chip_balance=175000 WHERE id=:id").param("id",user.id).update();
        user.client.post("/api/shop/FRAME_TWILIGHT/buy", buy(UUID.randomUUID())).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(75000));
        user.client.post("/api/shop/COLOR_TWILIGHT/buy", buy(UUID.randomUUID())).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(10000));
        user.client.post("/api/shop/equip", equip("FRAME_TWILIGHT")).andExpect(status().isOk()).andExpect(jsonPath("$.nameFrame").value("FRAME_TWILIGHT"));
        user.client.post("/api/shop/equip", equip("COLOR_TWILIGHT")).andExpect(status().isOk()).andExpect(jsonPath("$.nameColor").value("COLOR_TWILIGHT"));
        user.client.get("/api/me").andExpect(jsonPath("$.nameFrame").value("FRAME_TWILIGHT")).andExpect(jsonPath("$.nameColor").value("COLOR_TWILIGHT"));
    }

    @Test void nameFrameIsBoughtEquippedAndShownToOthers() throws Exception {
        var user = actor();
        user.client.get("/api/shop").andExpect(jsonPath("$.nameFrame").value("FRAME_NONE"))
            .andExpect(jsonPath("$.items[?(@.id=='FRAME_NONE')].owned").value(true))
            .andExpect(jsonPath("$.items[?(@.id=='FRAME_SILVER')].price").value(40000))
            .andExpect(jsonPath("$.items[?(@.id=='FRAME_GOLD')].price").value(65000))
            .andExpect(jsonPath("$.items[?(@.id=='FRAME_NEON')].price").value(100000))
            .andExpect(jsonPath("$.items[?(@.id=='FRAME_RAINBOW')].price").value(190000));
        jdbc.sql("UPDATE users SET chip_balance=110000 WHERE id=:id").param("id",user.id).update();
        user.client.post("/api/shop/FRAME_NEON/buy", buy(UUID.randomUUID())).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(10000));
        user.client.post("/api/shop/equip", equip("FRAME_GOLD")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_OWNED"));
        user.client.post("/api/shop/equip", equip("FRAME_NEON")).andExpect(status().isOk()).andExpect(jsonPath("$.nameFrame").value("FRAME_NEON"))
            .andExpect(jsonPath("$.avatar").value("AVATAR_BEGGAR"));

        user.client.get("/api/me").andExpect(jsonPath("$.nameFrame").value("FRAME_NEON"));
        user.client.post("/api/chat", "{\"channel\":\"baccarat\",\"body\":\"테두리\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.nameFrame").value("FRAME_NEON"));
        actor().client.get("/api/chat?channel=baccarat").andExpect(jsonPath("$.messages[-1].nameFrame").value("FRAME_NEON"));
        user.client.post("/api/seven-poker/rooms", "{\"requestId\":\""+UUID.randomUUID()+"\",\"name\":\"테두리 시험방\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.seats[0].nameFrame").value("FRAME_NEON"));
    }

    @Test void insufficientBalanceAndOpenPokerSeatAreRejected() throws Exception {
        var poor = actor();
        jdbc.sql("UPDATE users SET chip_balance=9000 WHERE id=:id").param("id",poor.id).update();
        poor.client.post("/api/shop/BACK_GOLD/buy", buy(UUID.randomUUID())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
        assertThat(balance(poor.id)).isEqualTo(9000);

        var seated = actor();
        seated.client.post("/api/seven-poker/rooms", "{\"requestId\":\""+UUID.randomUUID()+"\",\"name\":\"상점 시험방\"}").andExpect(status().isOk());
        seated.client.post("/api/shop/DEALER_MINT/buy", buy(UUID.randomUUID())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GAME_IN_PROGRESS"));
        assertThat(jdbc.sql("SELECT count(*) FROM user_items WHERE user_id=:id").param("id",seated.id).query(Long.class).single()).isZero();
    }
}
