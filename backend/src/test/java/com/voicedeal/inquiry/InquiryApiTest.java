package com.voicedeal.inquiry;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class InquiryApiTest extends PostgresIntegrationTest {
    record Actor(long id, ApiClient client) {}
    Actor actor(boolean admin) throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"문의시험\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        if (admin) jdbc.sql("UPDATE users SET role='ADMIN' WHERE id=:id").param("id",id).update();
        return new Actor(id,client);
    }
    String ask(UUID request, String title) { return "{\"requestId\":\""+request+"\",\"title\":\""+title+"\",\"body\":\"칩 충전이 안 돼요.\"}"; }
    String answer(UUID request, String text) { return "{\"requestId\":\""+request+"\",\"answer\":\""+text+"\"}"; }
    long inquiryId(Actor user) throws Exception {
        String json = user.client.get("/api/inquiries").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return Long.parseLong(json.replaceFirst("(?s).*?\"items\":\\[\\{\"id\":(\\d+).*", "$1"));
    }
    long count(String sql, long id) { return jdbc.sql(sql).param("id",id).query(Long.class).single(); }

    @Test void ordinaryMembersCannotUseInquiryBoxAndAnonymousCannotAsk() throws Exception {
        var user = actor(false);
        user.client.get("/api/admin/inquiries").andExpect(status().isForbidden());
        user.client.post("/api/admin/inquiries/1/answer", answer(UUID.randomUUID(), "답변")).andExpect(status().isForbidden());
        newClient().get("/api/inquiries").andExpect(status().isUnauthorized());
    }

    @Test void askIsIdempotentAndLimitedToThreeOpen() throws Exception {
        var user = actor(false); UUID key = UUID.randomUUID();
        user.client.post("/api/inquiries", ask(key, "충전 문의")).andExpect(status().isOk());
        user.client.post("/api/inquiries", ask(key, "충전 문의")).andExpect(status().isOk());
        user.client.post("/api/inquiries", ask(key, "다른 제목")).andExpect(status().isConflict());
        user.client.post("/api/inquiries", ask(UUID.randomUUID(), " ")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_TITLE"));
        assertThat(count("SELECT count(*) FROM inquiries WHERE user_id=:id", user.id)).isEqualTo(1);
        user.client.post("/api/inquiries", ask(UUID.randomUUID(), "두 번째")).andExpect(status().isOk());
        user.client.post("/api/inquiries", ask(UUID.randomUUID(), "세 번째")).andExpect(status().isOk());
        user.client.post("/api/inquiries", ask(UUID.randomUUID(), "네 번째")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOO_MANY_OPEN"));
        user.client.get("/api/inquiries").andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.open").value(3))
            .andExpect(jsonPath("$.items[0].title").value("세 번째")).andExpect(jsonPath("$.items[0].answer").doesNotExist());
    }

    @Test void answerShowsOnMyPageAndArrivesInInboxEachTime() throws Exception {
        var admin = actor(true); var user = actor(false); var other = actor(false);
        user.client.post("/api/inquiries", ask(UUID.randomUUID(), "충전 문의")).andExpect(status().isOk());
        long id = inquiryId(user);
        admin.client.get("/api/admin/inquiries").andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id=="+id+")].login_id").isNotEmpty());
        admin.client.get("/api/admin/dashboard").andExpect(jsonPath("$.openInquiries").isNumber());

        UUID key = UUID.randomUUID();
        admin.client.post("/api/admin/inquiries/"+id+"/answer", answer(key, "충전은 하루 한 번이에요.")).andExpect(status().isOk())
            .andExpect(jsonPath("$.messageId").isNumber());
        admin.client.post("/api/admin/inquiries/"+id+"/answer", answer(key, "충전은 하루 한 번이에요.")).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM user_messages WHERE user_id=:id", user.id)).isEqualTo(1);
        user.client.get("/api/inquiries").andExpect(jsonPath("$.open").value(0)).andExpect(jsonPath("$.items[0].answer").value("충전은 하루 한 번이에요."));
        user.client.get("/api/messages").andExpect(jsonPath("$.unread").value(1)).andExpect(jsonPath("$.items[0].title").value("문의 답변: 충전 문의"))
            .andExpect(jsonPath("$.items[0].chips").value(0));
        admin.client.get("/api/admin/inquiries?status=ANSWERED").andExpect(jsonPath("$.items[?(@.id=="+id+")].answered_by_login_id").isNotEmpty());

        admin.client.post("/api/admin/inquiries/"+id+"/answer", answer(UUID.randomUUID(), "고친 답변")).andExpect(status().isOk());
        user.client.get("/api/messages").andExpect(jsonPath("$.items[0].title").value("문의 답변 수정: 충전 문의"));
        assertThat(count("SELECT count(*) FROM user_messages WHERE user_id=:id", other.id)).isZero();
        other.client.get("/api/inquiries").andExpect(jsonPath("$.total").value(0));
        admin.client.post("/api/admin/inquiries/999999999/answer", answer(UUID.randomUUID(), "없음")).andExpect(status().isNotFound());
        admin.client.get("/api/admin/inquiries?status=WRONG").andExpect(status().isBadRequest());
    }

    String ignore(UUID request, boolean ignored) { return "{\"requestId\":\""+request+"\",\"ignored\":"+ignored+"}"; }

    @Test void ignoringClosesWithoutMessageFreesTheLimitAndCanBeUndoneOrAnswered() throws Exception {
        var admin = actor(true); var user = actor(false);
        for (String title : new String[] { "첫 문의", "둘째 문의", "셋째 문의" }) user.client.post("/api/inquiries", ask(UUID.randomUUID(), title)).andExpect(status().isOk());
        long id = inquiryId(user);
        user.client.post("/api/admin/inquiries/"+id+"/ignore", ignore(UUID.randomUUID(), true)).andExpect(status().isForbidden());

        UUID key = UUID.randomUUID();
        admin.client.post("/api/admin/inquiries/"+id+"/ignore", ignore(key, true)).andExpect(status().isOk()).andExpect(jsonPath("$.ignored").value(true));
        admin.client.post("/api/admin/inquiries/"+id+"/ignore", ignore(key, true)).andExpect(status().isOk());
        admin.client.post("/api/admin/inquiries/"+id+"/ignore", ignore(key, false)).andExpect(status().isConflict());
        // 닫은 문의는 알림이 없고, 답변 대기에서 빠지며, 회원의 대기 개수에도 세지 않아 새 문의를 남길 수 있다.
        assertThat(count("SELECT count(*) FROM user_messages WHERE user_id=:id", user.id)).isZero();
        user.client.get("/api/inquiries").andExpect(jsonPath("$.open").value(2)).andExpect(jsonPath("$.items[0].ignoredAt").isString())
            .andExpect(jsonPath("$.items[0].answer").doesNotExist());
        admin.client.get("/api/admin/inquiries?status=OPEN").andExpect(jsonPath("$.items[?(@.id=="+id+")]").isEmpty());
        admin.client.get("/api/admin/inquiries?status=IGNORED").andExpect(jsonPath("$.items[?(@.id=="+id+")].ignored_by_login_id").isNotEmpty());
        user.client.post("/api/inquiries", ask(UUID.randomUUID(), "넷째 문의")).andExpect(status().isOk());

        // 다시 열면 답변 대기로 돌아오고, 닫은 뒤에 답하면 닫힘 표시가 지워진다. 답한 문의는 닫을 수 없다.
        admin.client.post("/api/admin/inquiries/"+id+"/ignore", ignore(UUID.randomUUID(), false)).andExpect(status().isOk());
        admin.client.get("/api/admin/inquiries?status=OPEN").andExpect(jsonPath("$.items[?(@.id=="+id+")]").isNotEmpty());
        admin.client.post("/api/admin/inquiries/"+id+"/ignore", ignore(UUID.randomUUID(), true)).andExpect(status().isOk());
        admin.client.post("/api/admin/inquiries/"+id+"/answer", answer(UUID.randomUUID(), "그래도 답해요.")).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM inquiries WHERE id=:id AND ignored_at IS NULL AND answer IS NOT NULL", id)).isOne();
        admin.client.post("/api/admin/inquiries/"+id+"/ignore", ignore(UUID.randomUUID(), true)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("ALREADY_ANSWERED"));
        admin.client.post("/api/admin/inquiries/999999999/ignore", ignore(UUID.randomUUID(), true)).andExpect(status().isNotFound());
    }

    @Test void withdrawnMemberGetsAnswerWithoutMessage() throws Exception {
        var admin = actor(true); var user = actor(false);
        user.client.post("/api/inquiries", ask(UUID.randomUUID(), "탈퇴 전 문의")).andExpect(status().isOk());
        long id = inquiryId(user);
        jdbc.sql("UPDATE users SET status='WITHDRAWN', withdrawn_at=now() WHERE id=:id").param("id",user.id).update();
        admin.client.post("/api/admin/inquiries/"+id+"/answer", answer(UUID.randomUUID(), "확인했어요.")).andExpect(status().isOk())
            .andExpect(jsonPath("$.messageId").doesNotExist());
        assertThat(count("SELECT count(*) FROM user_messages WHERE user_id=:id", user.id)).isZero();
    }
}
