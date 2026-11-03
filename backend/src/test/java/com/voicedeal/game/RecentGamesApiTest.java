package com.voicedeal.game;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class RecentGamesApiTest extends PostgresIntegrationTest {
    record Actor(long id, ApiClient client) {}
    Actor actor() throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"최근게임\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        return new Actor(id, client);
    }
    /** 그 게임의 판에 hoursAgo시간 전에 앉은 것으로 둔다. */
    void sat(long userId, String game, int hoursAgo) {
        long session = jdbc.sql("INSERT INTO game_sessions(game_type,status,closed_at) VALUES(:game,'CLOSED',now()) RETURNING id").param("game", game).query(Long.class).single();
        jdbc.sql("INSERT INTO session_players(session_id,user_id,seat_no,joined_at,left_at) VALUES(:s,:u,1,now() - make_interval(hours => :h),now())")
            .param("s", session).param("u", userId).param("h", hoursAgo).update();
    }

    @Test void listsUpToFourGamesMostRecentFirstOnlyForMe() throws Exception {
        newClient().get("/api/me/recent-games").andExpect(status().isUnauthorized());
        var me = actor(); var other = actor();
        me.client.get("/api/me/recent-games").andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        sat(me.id, "SLOT", 5); sat(me.id, "BLACKJACK", 3); sat(me.id, "SLOT", 1);
        sat(me.id, "ROULETTE", 2); sat(me.id, "SIC_BO", 4); sat(me.id, "VIDEO_POKER", 6);
        sat(other.id, "HILO", 0);
        // 방을 만들면 바로 앉으므로 세븐 포커가 가장 최근이다.
        me.client.post("/api/seven-poker/rooms", "{\"requestId\":\""+UUID.randomUUID()+"\",\"name\":\"최근 게임 시험방\"}").andExpect(status().isOk());

        me.client.get("/api/me/recent-games").andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(4))
            .andExpect(jsonPath("$[0].game").value("SEVEN_POKER"))
            .andExpect(jsonPath("$[1].game").value("SLOT"))
            .andExpect(jsonPath("$[2].game").value("ROULETTE"))
            .andExpect(jsonPath("$[3].game").value("BLACKJACK"))
            .andExpect(jsonPath("$[0].lastPlayedAt").isString());
    }
}
