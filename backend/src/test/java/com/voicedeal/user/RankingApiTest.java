package com.voicedeal.user;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.PostgresIntegrationTest;

class RankingApiTest extends PostgresIntegrationTest {
    long member(String nickname, long balance, String role, String status) throws Exception {
        String login = uniqueLoginId();
        newClient().primeCsrf().post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\""+nickname+"\"}")
            .andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login", login).query(Long.class).single();
        jdbc.sql("UPDATE users SET chip_balance=:balance, role=:role, status=:status, withdrawn_at=CASE WHEN :status='WITHDRAWN' THEN now() END, "
            + "suspended_at=CASE WHEN :status='SUSPENDED' THEN now() END WHERE id=:id")
            .param("balance", balance).param("role", role).param("status", status).param("id", id).update();
        return id;
    }

    @Test void showsTopThreeActiveMembersWithoutLoginAndSkipsAdminsAndInactive() throws Exception {
        // 다른 테스트가 같은 스키마에 만든 회원보다 위에 오도록 아주 큰 잔액을 쓴다.
        member("관리자", 999_000_000_005L, "ADMIN", "ACTIVE");
        member("정지됨", 999_000_000_004L, "USER", "SUSPENDED");
        member("탈퇴함", 999_000_000_004L, "USER", "WITHDRAWN");
        member("일등", 999_000_000_003L, "USER", "ACTIVE");
        member("이등먼저", 999_000_000_002L, "USER", "ACTIVE");
        member("이등나중", 999_000_000_002L, "USER", "ACTIVE");
        member("사등", 999_000_000_001L, "USER", "ACTIVE");

        newClient().get("/api/ranking").andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(3))
            .andExpect(jsonPath("$.items[0].rank").value(1)).andExpect(jsonPath("$.items[0].nickname").value("일등"))
            .andExpect(jsonPath("$.items[0].balance").value(999_000_000_003L))
            .andExpect(jsonPath("$.items[1].nickname").value("이등먼저"))
            .andExpect(jsonPath("$.items[2].nickname").value("이등나중"))
            .andExpect(jsonPath("$.items[0].loginId").doesNotExist());
    }
}
