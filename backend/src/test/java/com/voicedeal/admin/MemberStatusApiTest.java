package com.voicedeal.admin;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class MemberStatusApiTest extends PostgresIntegrationTest {
    record Actor(long id, String login, ApiClient client) {}
    Actor actor(boolean admin) throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"정지시험\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        if (admin) jdbc.sql("UPDATE users SET role='ADMIN' WHERE id=:id").param("id",id).update();
        return new Actor(id,login,client);
    }
    String change(UUID request, String status, String reason) {
        return "{\"requestId\":\""+request+"\",\"status\":\""+status+"\",\"reason\":\""+reason+"\"}";
    }
    String login(String loginId) { return "{\"loginId\":\""+loginId+"\",\"password\":\"correct-horse\"}"; }
    String path(Actor target) { return "/api/admin/users/"+target.id+"/status"; }

    @Test void suspendEndsSessionsBlocksLoginAndCanBeLifted() throws Exception {
        var admin=actor(true); var target=actor(false);
        target.client.get("/api/me").andExpect(status().isOk());

        UUID key=UUID.randomUUID();
        admin.client.post(path(target),change(key,"SUSPENDED","도배 신고로 정지")).andExpect(status().isOk())
            .andExpect(jsonPath("$.statusBefore").value("ACTIVE")).andExpect(jsonPath("$.statusAfter").value("SUSPENDED"));
        admin.client.post(path(target),change(key,"SUSPENDED","도배 신고로 정지")).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT count(*) FROM admin_status_audits WHERE target_user_id=:id").param("id",target.id).query(Long.class).single()).isOne();

        // 쓰던 세션은 끝나고, 비밀번호가 맞으면 정지 안내를 받는다.
        target.client.get("/api/me").andExpect(status().isUnauthorized());
        var fresh=newClient().primeCsrf();
        fresh.post("/api/auth/login",login(target.login)).andExpect(status().isLocked()).andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        fresh.post("/api/auth/login","{\"loginId\":\""+target.login+"\",\"password\":\"wrong-horse\"}").andExpect(status().isUnauthorized());
        admin.client.get("/api/admin/users/"+target.id).andExpect(jsonPath("$.status").value("SUSPENDED"))
            .andExpect(jsonPath("$.status_reason").value("도배 신고로 정지")).andExpect(jsonPath("$.suspended_at").isString());

        admin.client.post(path(target),change(UUID.randomUUID(),"SUSPENDED","다시 정지 시도")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("UNCHANGED_STATUS"));
        admin.client.post(path(target),change(UUID.randomUUID(),"ACTIVE","소명 확인 후 해제")).andExpect(status().isOk());
        newClient().primeCsrf().post("/api/auth/login",login(target.login)).andExpect(status().isOk());
        admin.client.get("/api/admin/users/"+target.id).andExpect(jsonPath("$.status").value("ACTIVE")).andExpect(jsonPath("$.suspended_at").doesNotExist());
    }

    @Test void withdrawIsFinalAndAdminsSelfAndGamesAreProtected() throws Exception {
        var admin=actor(true); var other=actor(true); var target=actor(false);
        admin.client.post(path(admin),change(UUID.randomUUID(),"SUSPENDED","자기 계정 정지")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SELF_TARGET"));
        admin.client.post(path(other),change(UUID.randomUUID(),"SUSPENDED","관리자 정지 시도")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ADMIN_TARGET"));
        target.client.post(path(admin),change(UUID.randomUUID(),"SUSPENDED","회원이 관리자 정지")).andExpect(status().isForbidden());
        admin.client.post(path(target),change(UUID.randomUUID(),"BANNED","잘못된 상태 값")).andExpect(status().isBadRequest());
        admin.client.post(path(target),change(UUID.randomUUID(),"SUSPENDED","짧음")).andExpect(status().isBadRequest());

        // 포커 방에 앉아 있으면 바꾸지 않는다.
        target.client.post("/api/seven-poker/rooms","{\"requestId\":\""+UUID.randomUUID()+"\",\"name\":\"정지 시험방\"}").andExpect(status().isOk());
        admin.client.post(path(target),change(UUID.randomUUID(),"WITHDRAWN","규정 위반 탈퇴 처리")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("GAME_IN_PROGRESS"));
        String room=target.client.get("/api/seven-poker/rooms").andReturn().getResponse().getContentAsString().replaceFirst("(?s).*\"myRoomId\":(\\d+).*","$1");
        target.client.post("/api/seven-poker/rooms/"+room+"/leave","{\"requestId\":\""+UUID.randomUUID()+"\"}").andExpect(status().isOk());

        admin.client.post(path(target),change(UUID.randomUUID(),"WITHDRAWN","규정 위반 탈퇴 처리")).andExpect(status().isOk());
        target.client.get("/api/me").andExpect(status().isUnauthorized());
        newClient().primeCsrf().post("/api/auth/login",login(target.login)).andExpect(status().isUnauthorized());
        admin.client.post(path(target),change(UUID.randomUUID(),"ACTIVE","탈퇴 되돌리기 시도")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("ALREADY_WITHDRAWN"));
        assertThat(jdbc.sql("SELECT withdrawn_at IS NOT NULL FROM users WHERE id=:id").param("id",target.id).query(Boolean.class).single()).isTrue();
    }
}
