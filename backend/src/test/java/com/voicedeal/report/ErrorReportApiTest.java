package com.voicedeal.report;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

class ErrorReportApiTest extends PostgresIntegrationTest {
    record Actor(long id, ApiClient client) {}
    Actor actor(boolean admin) throws Exception {
        String login = uniqueLoginId();
        var client = newClient().primeCsrf();
        client.post("/api/auth/signup", "{\"loginId\":\""+login+"\",\"password\":\"correct-horse\",\"nickname\":\"신고시험\"}").andExpect(status().isCreated());
        long id = jdbc.sql("SELECT id FROM users WHERE login_id=:login").param("login",login).query(Long.class).single();
        if (admin) jdbc.sql("UPDATE users SET role='ADMIN' WHERE id=:id").param("id",id).update();
        return new Actor(id,client);
    }
    String report(UUID request, String message) {
        return "{\"requestId\":\""+request+"\",\"message\":\""+message+"\",\"route\":\"#/slot\",\"userAgent\":\"Chrome 시험\",\"appVersion\":\"index-abc.js\","
            + "\"clientErrors\":[\"TypeError: x is undefined\",\"API 500 /api/slot/spins\"]}";
    }
    String resolve(UUID request, boolean resolved) { return "{\"requestId\":\""+request+"\",\"resolved\":"+resolved+"}"; }
    long count(String sql, long id) { return jdbc.sql(sql).param("id",id).query(Long.class).single(); }

    @Test void memberReportIsStoredOnceWithClientErrorsAndAdminCanResolve() throws Exception {
        var admin = actor(true); var user = actor(false);
        newClient().primeCsrf().post("/api/error-reports", report(UUID.randomUUID(), "익명 신고")).andExpect(status().isUnauthorized());

        UUID key = UUID.randomUUID();
        user.client.post("/api/error-reports", report(key, "스핀이 멈췄어요")).andExpect(status().isOk()).andExpect(jsonPath("$.reportId").isNumber());
        user.client.post("/api/error-reports", report(key, "스핀이 멈췄어요")).andExpect(status().isOk());
        user.client.post("/api/error-reports", report(key, "다른 내용")).andExpect(status().isConflict());
        user.client.post("/api/error-reports", report(UUID.randomUUID(), " ")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_MESSAGE"));
        assertThat(count("SELECT count(*) FROM error_reports WHERE user_id=:id", user.id)).isOne();

        user.client.get("/api/admin/error-reports").andExpect(status().isForbidden());
        admin.client.get("/api/admin/dashboard").andExpect(jsonPath("$.openErrorReports").isNumber());
        String list = admin.client.get("/api/admin/error-reports?status=OPEN").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list).contains("스핀이 멈췄어요", "#/slot", "TypeError: x is undefined", "index-abc.js");
        long id = jdbc.sql("SELECT id FROM error_reports WHERE user_id=:id").param("id", user.id).query(Long.class).single();

        UUID resolveKey = UUID.randomUUID();
        admin.client.post("/api/admin/error-reports/"+id+"/resolve", resolve(resolveKey, true)).andExpect(status().isOk()).andExpect(jsonPath("$.resolved").value(true));
        admin.client.post("/api/admin/error-reports/"+id+"/resolve", resolve(resolveKey, true)).andExpect(status().isOk());
        admin.client.get("/api/admin/error-reports?status=OPEN").andExpect(jsonPath("$.items[?(@.id=="+id+")]").isEmpty());
        admin.client.get("/api/admin/error-reports?status=RESOLVED").andExpect(jsonPath("$.items[?(@.id=="+id+")].resolved_by_login_id").isNotEmpty());
        admin.client.post("/api/admin/error-reports/"+id+"/resolve", resolve(UUID.randomUUID(), false)).andExpect(status().isOk());
        admin.client.get("/api/admin/error-reports?status=OPEN").andExpect(jsonPath("$.items[?(@.id=="+id+")]").isNotEmpty());
        admin.client.post("/api/admin/error-reports/999999999/resolve", resolve(UUID.randomUUID(), true)).andExpect(status().isNotFound());
        admin.client.get("/api/admin/error-reports?status=WRONG").andExpect(status().isBadRequest());
    }

    static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
    String withImages(UUID request, String images) {
        return "{\"requestId\":\""+request+"\",\"message\":\"사진 신고\",\"route\":\"#/slot\",\"images\":["+images+"]}";
    }

    @Test void imagesAreCheckedStoredAndOnlyAdminsCanSeeThem() throws Exception {
        var admin = actor(true); var user = actor(false);
        String png = "{\"mimeType\":\"image/png\",\"data\":\"data:image/png;base64,"+PNG+"\"}";
        String fake = "{\"mimeType\":\"image/png\",\"data\":\""+java.util.Base64.getEncoder().encodeToString("<script>".getBytes())+"\"}";
        user.client.post("/api/error-reports", withImages(UUID.randomUUID(), fake)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        user.client.post("/api/error-reports", withImages(UUID.randomUUID(), String.join(",", png, png, png, png))).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        user.client.post("/api/error-reports", withImages(UUID.randomUUID(), "{\"mimeType\":\"image/png\",\"data\":\"!!!\"}")).andExpect(status().isBadRequest());

        UUID key = UUID.randomUUID();
        user.client.post("/api/error-reports", withImages(key, png + "," + png)).andExpect(status().isOk());
        user.client.post("/api/error-reports", withImages(key, png + "," + png)).andExpect(status().isOk());
        user.client.post("/api/error-reports", withImages(key, png)).andExpect(status().isConflict());
        long id = jdbc.sql("SELECT id FROM error_reports WHERE user_id=:id").param("id", user.id).query(Long.class).single();
        assertThat(count("SELECT count(*) FROM error_report_images WHERE report_id=:id", id)).isEqualTo(2);

        admin.client.get("/api/admin/error-reports?status=OPEN").andExpect(jsonPath("$.items[?(@.id=="+id+")].image_count").value(2));
        var image = admin.client.get("/api/admin/error-reports/"+id+"/images/1").andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "image/png")).andReturn().getResponse().getContentAsByteArray();
        assertThat(image).isEqualTo(java.util.Base64.getDecoder().decode(PNG));
        admin.client.get("/api/admin/error-reports/"+id+"/images/3").andExpect(status().isNotFound());
        user.client.get("/api/admin/error-reports/"+id+"/images/1").andExpect(status().isForbidden());
    }

    @Test void photosAreLimitedPerDayButReportsWithoutPhotosStillGoThrough() throws Exception {
        // 2026-11-11 점검 ⑱: 사진은 한 사람이 하루 9장까지. 넘으면 사진 없이 남기라고 안내한다.
        var user = actor(false);
        String png = "{\"mimeType\":\"image/png\",\"data\":\"data:image/png;base64,"+PNG+"\"}";
        String three = String.join(",", png, png, png);
        for (int i = 0; i < 3; i++) user.client.post("/api/error-reports", withImages(UUID.randomUUID(), three)).andExpect(status().isOk());
        user.client.post("/api/error-reports", withImages(UUID.randomUUID(), png)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("TOO_MANY_IMAGES"));
        user.client.post("/api/error-reports", report(UUID.randomUUID(), "사진 없이")).andExpect(status().isOk());
    }

    @Test void longFieldsAreCutAndReportsAreLimitedPerHour() throws Exception {
        var user = actor(false);
        String many = "[" + "\"오류\",".repeat(30) + "\"끝\"]";
        user.client.post("/api/error-reports", "{\"requestId\":\""+UUID.randomUUID()+"\",\"message\":\"많은 오류\",\"route\":\""+"r".repeat(300)+"\",\"clientErrors\":"+many+"}")
            .andExpect(status().isOk());
        assertThat(count("SELECT jsonb_array_length(client_errors) FROM error_reports WHERE user_id=:id", user.id)).isEqualTo(20);
        assertThat(count("SELECT length(route) FROM error_reports WHERE user_id=:id", user.id)).isEqualTo(200);
        for (int i = 0; i < 4; i++) user.client.post("/api/error-reports", report(UUID.randomUUID(), "신고 " + i)).andExpect(status().isOk());
        user.client.post("/api/error-reports", report(UUID.randomUUID(), "여섯 번째")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("TOO_MANY_REPORTS"));
    }
}
