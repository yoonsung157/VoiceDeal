package com.voicedeal.notice;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class NoticeApiTest extends PostgresIntegrationTest {
    record Actor(long id, ApiClient client) {}
    Actor actor(boolean admin) throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"공지시험\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        if (admin) jdbc.sql("UPDATE users SET role='ADMIN' WHERE id=:id").param("id",id).update();
        return new Actor(id,client);
    }
    static String create(UUID request, String body, OffsetDateTime startsAt, OffsetDateTime endsAt) {
        return "{\"requestId\":\""+request+"\",\"body\":\""+body+"\","
            + (startsAt == null ? "" : "\"startsAt\":\""+startsAt+"\",")
            + "\"endsAt\":\""+endsAt+"\"}";
    }
    static String close(UUID request) { return "{\"requestId\":\""+request+"\"}"; }
    long count(String sql) { return jdbc.sql(sql).query(Long.class).single(); }

    /** 테스트는 스키마를 같이 쓰므로 다른 테스트가 남긴 공지가 띠에 섞이지 않게 비운다. */
    @BeforeEach void clear() { jdbc.sql("DELETE FROM site_notices").update(); }

    @Test void nobodyButAdminsCanManageNoticesAndAnyoneCanReadTheBar() throws Exception {
        var user = actor(false);
        user.client.get("/api/admin/notices").andExpect(status().isForbidden());
        user.client.post("/api/admin/notices", create(UUID.randomUUID(), "점검", null, OffsetDateTime.now().plusHours(1))).andExpect(status().isForbidden());
        newClient().get("/api/notice").andExpect(status().isOk()).andExpect(jsonPath("$.notice").doesNotExist());
    }

    @Test void createdNoticeShowsToSignedOutVisitorsUntilClosedAndCreateIsIdempotent() throws Exception {
        var admin = actor(true);
        UUID key = UUID.randomUUID();
        String body = create(key, "  오늘 밤 11시  점검이 있어요 ", null, OffsetDateTime.now().plusHours(2));
        admin.client.post("/api/admin/notices", body).andExpect(status().isOk()).andExpect(jsonPath("$.notice.body").value("오늘 밤 11시 점검이 있어요"));
        admin.client.post("/api/admin/notices", body).andExpect(status().isOk());
        admin.client.post("/api/admin/notices", create(key, "다른 내용", null, OffsetDateTime.now().plusHours(2))).andExpect(status().isConflict());
        assertThat(count("SELECT count(*) FROM site_notices")).isEqualTo(1);
        long id = jdbc.sql("SELECT id FROM site_notices").query(Long.class).single();

        newClient().get("/api/notice").andExpect(status().isOk()).andExpect(jsonPath("$.notice.id").value(id))
            .andExpect(jsonPath("$.notice.body").value("오늘 밤 11시 점검이 있어요"));
        admin.client.get("/api/admin/notices").andExpect(jsonPath("$[0].id").value(id)).andExpect(jsonPath("$[0].showing").value(true))
            .andExpect(jsonPath("$[0].createdBy").isNotEmpty());

        UUID closeKey = UUID.randomUUID();
        admin.client.post("/api/admin/notices/"+id+"/close", close(closeKey)).andExpect(status().isOk());
        admin.client.post("/api/admin/notices/"+id+"/close", close(closeKey)).andExpect(status().isOk());
        newClient().get("/api/notice").andExpect(jsonPath("$.notice").doesNotExist());
        admin.client.get("/api/admin/notices").andExpect(jsonPath("$[0].showing").value(false)).andExpect(jsonPath("$[0].closedBy").isNotEmpty());
        admin.client.post("/api/admin/notices/999999999/close", close(UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test void onlyNoticesInsideTheirPeriodShowAndTheLatestStartWins() throws Exception {
        var admin = actor(true);
        admin.client.post("/api/admin/notices", create(UUID.randomUUID(), "먼저 건 공지", null, OffsetDateTime.now().plusHours(3))).andExpect(status().isOk());
        admin.client.post("/api/admin/notices", create(UUID.randomUUID(), "내일 공지", OffsetDateTime.now().plusDays(1), OffsetDateTime.now().plusDays(2))).andExpect(status().isOk());
        newClient().get("/api/notice").andExpect(jsonPath("$.notice.body").value("먼저 건 공지"));
        admin.client.post("/api/admin/notices", create(UUID.randomUUID(), "나중에 건 공지", null, OffsetDateTime.now().plusHours(1))).andExpect(status().isOk());
        newClient().get("/api/notice").andExpect(jsonPath("$.notice.body").value("나중에 건 공지"));
        // 기간이 지나면 보이지 않는다.
        jdbc.sql("UPDATE site_notices SET starts_at = now() - interval '2 hours', ends_at = now() - interval '1 minute' WHERE body <> '내일 공지'").update();
        newClient().get("/api/notice").andExpect(jsonPath("$.notice").doesNotExist());
    }

    @Test void rejectsEmptyLongOrBadPeriods() throws Exception {
        var admin = actor(true);
        OffsetDateTime soon = OffsetDateTime.now().plusHours(1);
        admin.client.post("/api/admin/notices", create(UUID.randomUUID(), " ", null, soon)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_NOTICE"));
        admin.client.post("/api/admin/notices", create(UUID.randomUUID(), "가".repeat(201), null, soon)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_NOTICE"));
        admin.client.post("/api/admin/notices", create(UUID.randomUUID(), "지난 공지", null, OffsetDateTime.now().minusMinutes(1))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
        admin.client.post("/api/admin/notices", create(UUID.randomUUID(), "긴 공지", null, OffsetDateTime.now().plusDays(31))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
        admin.client.post("/api/admin/notices", "{\"requestId\":\""+UUID.randomUUID()+"\",\"body\":\"형식\",\"endsAt\":\"내일\"}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
        assertThat(count("SELECT count(*) FROM site_notices")).isZero();
    }
}
