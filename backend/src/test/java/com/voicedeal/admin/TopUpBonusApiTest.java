package com.voicedeal.admin;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class TopUpBonusApiTest extends PostgresIntegrationTest {
    record Actor(long id, ApiClient client) {}
    Actor actor(boolean admin) throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"충전시험\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        if (admin) jdbc.sql("UPDATE users SET role='ADMIN' WHERE id=:id").param("id",id).update();
        return new Actor(id,client);
    }
    String grant(UUID request, int extra, String reason) {
        return "{\"requestId\":\""+request+"\",\"extra\":"+extra+",\"reason\":\""+reason+"\"}";
    }
    String path(Actor target) { return "/api/admin/users/"+target.id+"/top-up-bonus"; }
    /** 충전 조건(잔액 100칩 미만)을 맞춘 뒤 무료 충전을 누른다. */
    org.springframework.test.web.servlet.ResultActions topUp(Actor target) throws Exception {
        jdbc.sql("UPDATE users SET chip_balance=0 WHERE id=:id").param("id",target.id).update();
        return target.client.post("/api/chips/top-up","{\"requestId\":\""+UUID.randomUUID()+"\"}");
    }

    @Test void adminGrantsExtraTopUpsForToday() throws Exception {
        var admin=actor(true); var target=actor(false);
        for (int i=0;i<4;i++) topUp(target).andExpect(status().isOk());
        topUp(target).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOP_UP_DAILY_LIMIT"));

        UUID key=UUID.randomUUID();
        admin.client.post(path(target),grant(key,2,"이벤트 보상 지급")).andExpect(status().isOk())
            .andExpect(jsonPath("$.extra").value(2)).andExpect(jsonPath("$.usedToday").value(4)).andExpect(jsonPath("$.limitToday").value(6));
        // 같은 요청을 다시 보내도 한 번만 더해진다.
        admin.client.post(path(target),grant(key,2,"이벤트 보상 지급")).andExpect(status().isOk()).andExpect(jsonPath("$.limitToday").value(6));
        assertThat(jdbc.sql("SELECT count(*) FROM admin_top_up_grants WHERE target_user_id=:id").param("id",target.id).query(Long.class).single()).isOne();
        admin.client.get("/api/admin/users/"+target.id).andExpect(jsonPath("$.top_up_used_today").value(4)).andExpect(jsonPath("$.top_up_limit_today").value(6));

        topUp(target).andExpect(status().isOk()).andExpect(jsonPath("$.remainingToday").value(1));
        topUp(target).andExpect(status().isOk()).andExpect(jsonPath("$.remainingToday").value(0));
        topUp(target).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("오늘 무료 충전 6번을 모두 썼어요. 한국 시간 0시에 다시 채워져요."));
    }

    @Test void rejectsBadInputAndNonAdmins() throws Exception {
        var admin=actor(true); var target=actor(false);
        admin.client.post(path(target),grant(UUID.randomUUID(),0,"이벤트 보상 지급")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_EXTRA"));
        admin.client.post(path(target),grant(UUID.randomUUID(),21,"이벤트 보상 지급")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_EXTRA"));
        admin.client.post(path(target),grant(UUID.randomUUID(),1,"짧음")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REASON"));
        target.client.post(path(target),grant(UUID.randomUUID(),5,"스스로 더 받기")).andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT count(*) FROM admin_top_up_grants WHERE target_user_id=:id").param("id",target.id).query(Long.class).single()).isZero();
        admin.client.get("/api/admin/users/"+target.id).andExpect(jsonPath("$.top_up_used_today").value(0)).andExpect(jsonPath("$.top_up_limit_today").value(4));
    }
}
