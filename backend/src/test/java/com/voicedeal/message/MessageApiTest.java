package com.voicedeal.message;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class MessageApiTest extends PostgresIntegrationTest {
    record Actor(long id, ApiClient client) {}
    Actor actor(boolean admin) throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"메시지시험\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        if (admin) jdbc.sql("UPDATE users SET role='ADMIN' WHERE id=:id").param("id",id).update();
        return new Actor(id,client);
    }
    String send(UUID request, Long userId, String title, long chips) {
        return "{\"requestId\":\""+request+"\",\"userId\":"+userId+",\"title\":\""+title+"\",\"body\":\"이벤트 보상입니다.\",\"chips\":"+chips+"}";
    }
    long balance(long id) { return jdbc.sql("SELECT chip_balance FROM users WHERE id=:id").param("id",id).query(Long.class).single(); }
    long inboxId(Actor user) throws Exception {
        String json = user.client.get("/api/messages").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return Long.parseLong(json.replaceFirst("(?s).*?\"items\":\\[\\{\"id\":(\\d+).*", "$1"));
    }
    String claim(UUID request) { return "{\"requestId\":\""+request+"\"}"; }

    @Test void ordinaryMembersCannotSendAndAnonymousCannotReadInbox() throws Exception {
        var user = actor(false);
        user.client.post("/api/admin/messages", send(UUID.randomUUID(), user.id, "공지", 1000)).andExpect(status().isForbidden());
        user.client.get("/api/admin/messages").andExpect(status().isForbidden());
        newClient().get("/api/messages").andExpect(status().isUnauthorized());
        assertThat(jdbc.sql("SELECT count(*) FROM user_messages WHERE user_id=:id").param("id",user.id).query(Long.class).single()).isZero();
    }

    @Test void sendIsIdempotentAndChipsArriveOnlyWhenClaimedOnce() throws Exception {
        var admin = actor(true); var user = actor(false); UUID key = UUID.randomUUID();
        String body = send(key, user.id, "출석 보상", 2500);
        admin.client.post("/api/admin/messages", body).andExpect(status().isOk()).andExpect(jsonPath("$.recipients").value(1));
        admin.client.post("/api/admin/messages", body).andExpect(status().isOk());
        admin.client.post("/api/admin/messages", send(key, user.id, "다른 제목", 2500)).andExpect(status().isConflict());
        assertThat(balance(user.id)).isEqualTo(10000);
        user.client.get("/api/messages").andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.unread").value(1))
            .andExpect(jsonPath("$.unclaimed").value(1)).andExpect(jsonPath("$.items[0].chips").value(2500));

        long id = inboxId(user); UUID claimKey = UUID.randomUUID();
        user.client.post("/api/messages/"+id+"/claim", claim(claimKey)).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(12500));
        user.client.post("/api/messages/"+id+"/claim", claim(claimKey)).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(12500));
        user.client.post("/api/messages/"+id+"/claim", claim(UUID.randomUUID())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_CLAIMED"));
        assertThat(balance(user.id)).isEqualTo(12500);
        user.client.get("/api/messages").andExpect(jsonPath("$.unread").value(0)).andExpect(jsonPath("$.unclaimed").value(0)).andExpect(jsonPath("$.items[0].claimed").value(true));
        var ledger = jdbc.sql("SELECT type, amount, balance_after FROM chip_transactions WHERE user_id=:id ORDER BY id DESC LIMIT 1").param("id",user.id).query().singleRow();
        assertThat(ledger).containsEntry("type","MESSAGE_GIFT").containsEntry("amount",2500L).containsEntry("balance_after",12500L);
        admin.client.get("/api/admin/transactions?userId="+user.id).andExpect(jsonPath("$.items[0].reason").value("출석 보상"))
            .andExpect(jsonPath("$.items[0].admin_user_id").value(admin.id));
        admin.client.get("/api/admin/messages").andExpect(jsonPath("$.items[0].claimed_count").value(1)).andExpect(jsonPath("$.items[0].target_user_id").value(user.id));
    }

    @Test void broadcastReachesActiveMembersOnlyAndOthersCannotTouchMessages() throws Exception {
        var admin = actor(true); var user = actor(false); var other = actor(false); var gone = actor(false);
        jdbc.sql("UPDATE users SET status='WITHDRAWN', withdrawn_at=now() WHERE id=:id").param("id",gone.id).update();
        long active = jdbc.sql("SELECT count(*) FROM users WHERE status='ACTIVE'").query(Long.class).single();
        admin.client.post("/api/admin/messages", send(UUID.randomUUID(), null, "점검 안내", 0)).andExpect(status().isOk())
            .andExpect(jsonPath("$.audience").value("ALL")).andExpect(jsonPath("$.recipients").value(active));
        assertThat(jdbc.sql("SELECT count(*) FROM user_messages WHERE user_id=:id").param("id",gone.id).query(Long.class).single()).isZero();
        long id = inboxId(user);
        user.client.post("/api/messages/"+id+"/claim", claim(UUID.randomUUID())).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NO_CHIPS"));
        other.client.post("/api/messages/"+id+"/read", "{}").andExpect(status().isNotFound());
        other.client.post("/api/messages/"+id+"/claim", claim(UUID.randomUUID())).andExpect(status().isNotFound());
        user.client.post("/api/messages/"+id+"/read", "{}").andExpect(status().isNoContent());
        user.client.get("/api/messages").andExpect(jsonPath("$.items[0].read").value(true));
        admin.client.post("/api/admin/messages", send(UUID.randomUUID(), gone.id, "탈퇴 회원", 100)).andExpect(status().isConflict());
    }

    @Test void deleteHidesReadOrAllMessagesButKeepsUnclaimedChips() throws Exception {
        var admin = actor(true); var user = actor(false); var other = actor(false);
        for (String title : new String[]{ "공지1", "공지2", "칩 보상" })
            admin.client.post("/api/admin/messages", send(UUID.randomUUID(), user.id, title, title.equals("칩 보상") ? 500 : 0)).andExpect(status().isOk());
        admin.client.post("/api/admin/messages", send(UUID.randomUUID(), other.id, "다른 회원", 0)).andExpect(status().isOk());
        long gift = inboxId(user);
        user.client.post("/api/messages/"+gift+"/read", "{}").andExpect(status().isNoContent());
        user.client.post("/api/messages/"+(gift-1)+"/read", "{}").andExpect(status().isNoContent());

        // 읽은 메시지만: 읽은 공지2는 지우고, 읽었지만 칩을 안 받은 칩 보상은 남긴다.
        user.client.post("/api/messages/delete", "{\"scope\":\"READ\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted").value(1)).andExpect(jsonPath("$.kept").value(1));
        user.client.get("/api/messages").andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.unread").value(1));
        user.client.post("/api/messages/"+(gift-1)+"/read", "{}").andExpect(status().isNotFound());

        user.client.post("/api/messages/delete", "{\"scope\":\"ALL\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted").value(1)).andExpect(jsonPath("$.kept").value(1));
        user.client.get("/api/messages").andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.unclaimed").value(1));
        user.client.post("/api/messages/"+gift+"/claim", claim(UUID.randomUUID())).andExpect(status().isOk());
        user.client.post("/api/messages/delete", "{\"scope\":\"ALL\"}").andExpect(jsonPath("$.deleted").value(1)).andExpect(jsonPath("$.kept").value(0));
        user.client.get("/api/messages").andExpect(jsonPath("$.total").value(0));

        other.client.get("/api/messages").andExpect(jsonPath("$.total").value(1));
        admin.client.get("/api/admin/messages").andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT count(*) FROM user_messages WHERE user_id=:id").param("id",user.id).query(Long.class).single()).isEqualTo(3);
        user.client.post("/api/messages/delete", "{\"scope\":\"SOME\"}").andExpect(status().isBadRequest());
        newClient().primeCsrf().post("/api/messages/delete", "{\"scope\":\"ALL\"}").andExpect(status().isUnauthorized());
    }

    @Test void invalidInputsAreRejectedWithoutWriting() throws Exception {
        var admin = actor(true); var user = actor(false);
        for (String body : new String[]{ send(UUID.randomUUID(), user.id, "", 0), send(UUID.randomUUID(), user.id, "제목", -1),
                send(UUID.randomUUID(), user.id, "제목", 10_000_001), send(UUID.randomUUID(), user.id, "제목", 0).replace("\"chips\":0", "\"chips\":1.5"),
                send(UUID.randomUUID(), 0L, "제목", 0) })
            admin.client.post("/api/admin/messages", body).andExpect(status().isBadRequest());
        admin.client.post("/api/admin/messages", send(UUID.randomUUID(), 999_999_999L, "제목", 0)).andExpect(status().isNotFound());
        admin.client.withoutCsrfHeader().post("/api/admin/messages", send(UUID.randomUUID(), user.id, "제목", 0)).andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT count(*) FROM user_messages WHERE user_id=:id").param("id",user.id).query(Long.class).single()).isZero();
    }

    @Test void seatedMembersMustLeaveBeforeClaiming() throws Exception {
        var admin = actor(true); var user = actor(false);
        admin.client.post("/api/admin/messages", send(UUID.randomUUID(), user.id, "보상", 1000)).andExpect(status().isOk());
        user.client.post("/api/seven-poker/rooms", "{\"requestId\":\""+UUID.randomUUID()+"\",\"name\":\"받기 시험방\"}").andExpect(status().isOk());
        user.client.post("/api/messages/"+inboxId(user)+"/claim", claim(UUID.randomUUID())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GAME_IN_PROGRESS"));
        assertThat(balance(user.id)).isEqualTo(10000);
    }

    @Test void simultaneousClaimsWithDifferentKeysPayOnce() throws Exception {
        var admin = actor(true); var user = actor(false);
        admin.client.post("/api/admin/messages", send(UUID.randomUUID(), user.id, "동시 받기", 3000)).andExpect(status().isOk());
        long id = inboxId(user);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> user.client.post("/api/messages/"+id+"/claim", claim(UUID.randomUUID())).andReturn().getResponse().getStatus());
            var second = pool.submit(() -> user.client.post("/api/messages/"+id+"/claim", claim(UUID.randomUUID())).andReturn().getResponse().getStatus());
            assertThat(java.util.List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(balance(user.id)).isEqualTo(13000);
    }
}
