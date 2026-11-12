package com.voicedeal.admin;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.voicedeal.common.ApiException;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class AdminApiTest extends PostgresIntegrationTest {
    @Autowired AdminService service;
    record Actor(long id, ApiClient client) {}
    Actor actor(boolean admin) throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"관리시험\",\"role\":\"ADMIN\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        if (admin) jdbc.sql("UPDATE users SET role='ADMIN' WHERE id=:id").param("id",id).update();
        return new Actor(id,client);
    }
    String command(UUID request, long expected, long balance, String reason) {
        return "{\"requestId\":\""+request+"\",\"expectedBalance\":"+expected+",\"balance\":"+balance+",\"reason\":\""+reason+"\"}";
    }
    long balance(long id) { return jdbc.sql("SELECT chip_balance FROM users WHERE id=:id").param("id",id).query(Long.class).single(); }
    long count(String table, String column, long id) { return jdbc.sql("SELECT count(*) FROM "+table+" WHERE "+column+"=:id").param("id",id).query(Long.class).single(); }

    @Test void anonymousAndOrdinaryMembersCannotReadOrWriteAndSignupCannotGrantAdmin() throws Exception {
        newClient().get("/api/admin/dashboard").andExpect(status().isUnauthorized());
        var user=actor(false);
        user.client.get("/api/me").andExpect(jsonPath("$.role").value("USER"));
        for (String endpoint : new String[]{"dashboard","users","games","transactions","users/"+user.id})
            user.client.get("/api/admin/"+endpoint).andExpect(status().isForbidden());
        user.client.post("/api/admin/users/"+user.id+"/balance",command(UUID.randomUUID(),10000,20000,"시험 보상 지급"))
            .andExpect(status().isForbidden());
        assertThat(balance(user.id)).isEqualTo(10000);
    }
    @Test void roleRevocationAndInactiveAdminTakeEffectWithoutRelogin() throws Exception {
        var admin=actor(true);
        admin.client.get("/api/me").andExpect(jsonPath("$.role").value("ADMIN"));
        admin.client.get("/api/admin/dashboard").andExpect(status().isOk())
            .andExpect(jsonPath("$.offsiteBackup.state").value("NONE")).andExpect(jsonPath("$.members").exists())
            .andExpect(jsonPath("$.server.disk.totalBytes").isNumber()).andExpect(jsonPath("$.server.heap.maxBytes").isNumber())
            .andExpect(jsonPath("$.server.errors.last24h").isNumber());
        jdbc.sql("UPDATE users SET role='USER' WHERE id=:id").param("id",admin.id).update();
        admin.client.get("/api/admin/dashboard").andExpect(status().isForbidden());
        jdbc.sql("UPDATE users SET role='ADMIN', status='WITHDRAWN', withdrawn_at=now() WHERE id=:id").param("id",admin.id).update();
        admin.client.get("/api/admin/dashboard").andExpect(status().isForbidden());
    }
    @Test void absoluteBalanceUpdatesWriteLedgerAuditAndIdempotentResponse() throws Exception {
        var admin=actor(true); var target=actor(false); UUID key=UUID.randomUUID();
        String path="/api/admin/users/"+target.id+"/balance", body=command(key,10000,12555,"게임 오류 보상 지급");
        admin.client.post(path,body).andExpect(status().isOk()).andExpect(jsonPath("$.delta").value(2555));
        admin.client.post(path,body).andExpect(status().isOk()).andExpect(jsonPath("$.balanceAfter").value(12555));
        assertThat(balance(target.id)).isEqualTo(12555);
        assertThat(count("admin_balance_audits","target_user_id",target.id)).isEqualTo(1);
        var audit=jdbc.sql("SELECT a.*,t.amount,t.user_id FROM admin_balance_audits a JOIN chip_transactions t ON t.id=a.chip_transaction_id WHERE target_user_id=:id").param("id",target.id).query().singleRow();
        assertThat(audit).containsEntry("admin_user_id",admin.id).containsEntry("amount",2555L).containsEntry("user_id",target.id);
        admin.client.post(path,command(key,10000,13000,"게임 오류 보상 지급")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
        admin.client.post(path,command(UUID.randomUUID(),12555,0,"관리자 회수 처리")).andExpect(status().isOk()).andExpect(jsonPath("$.delta").value(-12555));
        assertThat(balance(target.id)).isZero();
    }
    @Test void staleBalanceInvalidAmountsAndMissingCsrfNeverChangeFunds() throws Exception {
        var admin=actor(true); var target=actor(false); String path="/api/admin/users/"+target.id+"/balance";
        admin.client.post(path,command(UUID.randomUUID(),9999,20000,"시험 보상 지급")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_BALANCE"));
        for (long amount:new long[]{-1,1_000_000_000_001L}) admin.client.post(path,command(UUID.randomUUID(),10000,amount,"시험 보상 지급")).andExpect(status().isBadRequest());
        admin.client.post(path,command(UUID.randomUUID(),10000,20000,"짧음")).andExpect(status().isBadRequest());
        // 관리자는 자기 잔액을 바꿀 수 없다(2026-11-11 점검 ⑪).
        admin.client.post("/api/admin/users/"+admin.id+"/balance",command(UUID.randomUUID(),10000,99999,"자기 잔액 올리기"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SELF_TARGET"));
        assertThat(balance(admin.id)).isEqualTo(10000);
        admin.client.post(path,command(UUID.randomUUID(),10000,10000,"시험 보상 지급")).andExpect(status().isBadRequest());
        admin.client.post(path,command(UUID.randomUUID(),10000,20000,"시험 보상 지급").replace("20000","1.5")).andExpect(status().isBadRequest());
        admin.client.withoutCsrfHeader().post(path,command(UUID.randomUUID(),10000,20000,"시험 보상 지급")).andExpect(status().isForbidden());
        assertThat(balance(target.id)).isEqualTo(10000); assertThat(count("admin_balance_audits","target_user_id",target.id)).isZero();
    }
    @Test void historyFiltersAndPaginationAreBoundedAndDoNotExposeSecrets() throws Exception {
        var admin=actor(true); var target=actor(false);
        var member=admin.client.get("/api/admin/users/"+target.id).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(member).doesNotContain("password", "hash", "token");
        admin.client.get("/api/admin/users?search=관리시험&page=0").andExpect(status().isOk()).andExpect(jsonPath("$.pageSize").value(25));
        // 탈퇴한 회원은 목록에 나오지 않지만 회원 번호로 상세는 볼 수 있다.
        var gone=actor(false);
        jdbc.sql("UPDATE users SET status='WITHDRAWN', withdrawn_at=now() WHERE id=:id").param("id",gone.id).update();
        String login=jdbc.sql("SELECT login_id FROM users WHERE id=:id").param("id",gone.id).query(String.class).single();
        admin.client.get("/api/admin/users?search="+login).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.items").isEmpty());
        admin.client.get("/api/admin/users?search="+jdbc.sql("SELECT login_id FROM users WHERE id=:id").param("id",target.id).query(String.class).single())
            .andExpect(jsonPath("$.total").value(1));
        admin.client.get("/api/admin/users/"+gone.id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WITHDRAWN"));
        admin.client.get("/api/admin/transactions?userId="+target.id).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].type").value("INITIAL_GRANT"));
        admin.client.get("/api/admin/games?userId="+target.id+"&game=BACCARAT").andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        admin.client.get("/api/admin/transactions?game=bad").andExpect(status().isBadRequest());
        admin.client.get("/api/admin/users?page=-1").andExpect(status().isBadRequest());
        admin.client.get("/api/admin/games?from=2026-12-01&to=2026-01-01").andExpect(status().isBadRequest());
        admin.client.get("/api/admin/dashboard").andExpect(status().isOk()).andExpect(jsonPath("$.timezone").value("Asia/Seoul"));
    }
    @Test void inProgressAndSeatedUsersCannotBeAdjusted() throws Exception {
        var admin=actor(true); var target=actor(false);
        // Deterministic unfinished bet; no random game result affects this guard test.
        long session=jdbc.sql("INSERT INTO game_sessions(game_type,status) VALUES('BACCARAT','OPEN') RETURNING id").query(Long.class).single();
        long player=jdbc.sql("INSERT INTO session_players(session_id,user_id,seat_no) VALUES(:session,:user,1) RETURNING id").param("session",session).param("user",target.id).query(Long.class).single();
        long round=jdbc.sql("INSERT INTO game_rounds(session_id,round_no,status,rules_snapshot) VALUES(:session,1,'IN_PROGRESS','{}') RETURNING id").param("session",session).query(Long.class).single();
        long bet=jdbc.sql("INSERT INTO bets(round_id,session_player_id,target,stake_amount,status) VALUES(:round,:player,'PLAYER',100,'ACCEPTED') RETURNING id").param("round",round).param("player",player).query(Long.class).single();
        admin.client.post("/api/admin/users/"+target.id+"/balance",command(UUID.randomUUID(),balance(target.id),20000,"시험 보상 지급")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GAME_IN_PROGRESS"));
        // 게임 기록 줄마다 그 베팅의 마지막 칩 거래 직후 잔액(당시 잔액)이 온다. 지금 잔액과 다르게 두고 확인한다.
        long request=jdbc.sql("INSERT INTO action_requests(user_id,request_id,action_type,request_hash,response_body) VALUES(:user,:rid,'BACCARAT_ROUND',repeat('a',64),'{}') RETURNING id")
            .param("user",target.id).param("rid",UUID.randomUUID()).query(Long.class).single();
        jdbc.sql("INSERT INTO chip_transactions(user_id,action_request_id,bet_id,type,amount,balance_after) VALUES(:user,:req,:bet,'BET_DEBIT',-100,9900),(:user,:req,:bet,'SETTLEMENT',200,10100)")
            .param("user",target.id).param("req",request).param("bet",bet).update();
        jdbc.sql("UPDATE users SET chip_balance=12345 WHERE id=:id").param("id",target.id).update();
        admin.client.get("/api/admin/games?userId="+target.id).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].balance_at_time").value(10100));
        // 룰렛은 한 줄에 여러 자리라 자리:금액 목록이 함께 온다.
        long rSession=jdbc.sql("INSERT INTO game_sessions(game_type,status) VALUES('ROULETTE','OPEN') RETURNING id").query(Long.class).single();
        long rPlayer=jdbc.sql("INSERT INTO session_players(session_id,user_id,seat_no) VALUES(:session,:user,1) RETURNING id").param("session",rSession).param("user",target.id).query(Long.class).single();
        long rRound=jdbc.sql("INSERT INTO game_rounds(session_id,round_no,status,rules_snapshot,settled_at) VALUES(:session,1,'SETTLED','{}',now()) RETURNING id").param("session",rSession).query(Long.class).single();
        jdbc.sql("INSERT INTO bets(round_id,session_player_id,target,stake_amount,status,outcome,payout_amount,settled_at) VALUES(:round,:player,'ROULETTE',1500,'SETTLED','WIN',2000,now())").param("round",rRound).param("player",rPlayer).update();
        jdbc.sql("INSERT INTO roulette_results(round_id,winning_number,bets,total_payout) VALUES(:round,1,CAST(:bets AS jsonb),2000)").param("round",rRound)
            .param("bets","[{\"spot\":\"RED\",\"amount\":1000},{\"spot\":\"17\",\"amount\":500}]").update();
        admin.client.get("/api/admin/games?userId="+target.id+"&game=ROULETTE").andExpect(status().isOk()).andExpect(jsonPath("$.items[0].roulette_spots").value("RED:1000,17:500"));
        var seated=actor(false);
        seated.client.post("/api/seven-poker/rooms","{\"requestId\":\""+UUID.randomUUID()+"\",\"name\":\"관리 시험방\"}").andExpect(status().isOk());
        admin.client.post("/api/admin/users/"+seated.id+"/balance",command(UUID.randomUUID(),10000,20000,"시험 보상 지급")).andExpect(status().isConflict());
    }
    @Test void simultaneousDifferentAdjustmentsCannotOverwriteEachOther() throws Exception {
        var admin=actor(true); var other=actor(true); var target=actor(false);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var first=pool.submit(() -> adjustOutcome(admin.id,target.id,20000));
            var second=pool.submit(() -> adjustOutcome(other.id,target.id,30000));
            assertThat(java.util.List.of(first.get(),second.get())).containsExactlyInAnyOrder("OK","STALE_BALANCE");
        }
        assertThat(count("admin_balance_audits","target_user_id",target.id)).isEqualTo(1);
    }
    @Test void failedAuditRollsBackBalanceLedgerAndRequestTogether() throws Exception {
        var admin=actor(true); var target=actor(false);
        String name="reject_audit_"+target.id;
        jdbc.sql("CREATE FUNCTION "+name+"() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.target_user_id="+target.id+" THEN RAISE EXCEPTION 'audit test failure'; END IF; RETURN NEW; END $$").update();
        jdbc.sql("CREATE TRIGGER "+name+" BEFORE INSERT ON admin_balance_audits FOR EACH ROW EXECUTE FUNCTION "+name+"()").update();
        UUID key=UUID.randomUUID();
        try {
            assertThatThrownBy(() -> service.changeBalance(admin.id,target.id,key,10000L,20000L,"시험 보상 지급")).isInstanceOf(RuntimeException.class);
            assertThat(balance(target.id)).isEqualTo(10000);
            assertThat(count("chip_transactions","user_id",target.id)).isEqualTo(1);
            assertThat(jdbc.sql("SELECT count(*) FROM action_requests WHERE user_id=:id AND request_id=:key").param("id",admin.id).param("key",key).query(Long.class).single()).isZero();
        } finally {
            jdbc.sql("DROP TRIGGER "+name+" ON admin_balance_audits").update(); jdbc.sql("DROP FUNCTION "+name+"()").update();
        }
    }
    String adjustOutcome(long admin,long user,long amount) {
        try { service.changeBalance(admin,user,UUID.randomUUID(),10000L,amount,"동시 수정 시험"); return "OK"; }
        catch(ApiException e) { return e.code(); }
    }
}
