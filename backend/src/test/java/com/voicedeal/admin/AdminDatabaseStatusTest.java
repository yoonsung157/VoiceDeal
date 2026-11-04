package com.voicedeal.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.voicedeal.chat.ChatCleanup;
import com.voicedeal.chat.ChatService;
import com.voicedeal.common.CleanupHistory;
import com.voicedeal.common.RecordCleanup;
import com.voicedeal.common.RecordCleanupService;
import com.voicedeal.support.ApiClient;
import com.voicedeal.support.PostgresIntegrationTest;

import tools.jackson.databind.ObjectMapper;

/** 관리자 대시보드의 DB 크기·큰 표·정리 작업 결과(일반 회원 차단은 AdminApiTest). 정리 스케줄러는 테스트에서 꺼져 있어 직접 한 번 돌린다. */
class AdminDatabaseStatusTest extends PostgresIntegrationTest {

	@Autowired
	ChatService chat;

	@Autowired
	RecordCleanupService records;

	@Autowired
	CleanupHistory history;

	@Test
	void adminSeesDatabaseSizeLargestTablesAndWhatTheLastCleanupRemoved() throws Exception {
		long userId = signup();
		ApiClient admin = adminClient();
		chat.purge();
		for (String body : List.of("옛날 말 하나", "옛날 말 둘")) {
			jdbc.sql("INSERT INTO chat_messages (channel, user_id, body, created_at) VALUES ('slot', :id, :body, now() - interval '1 day 1 minute')")
					.param("id", userId).param("body", body).update();
		}

		new ChatCleanup(chat, history).purge();
		new RecordCleanup(records, history).run();

		String json = admin.get("/api/admin/dashboard").andExpect(status().isOk())
				.andExpect(jsonPath("$.database.totalBytes").isNumber())
				.andReturn().getResponse().getContentAsString();
		@SuppressWarnings("unchecked")
		Map<String, Object> database = (Map<String, Object>) new ObjectMapper().readValue(json, Map.class).get("database");
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> tables = (List<Map<String, Object>>) database.get("tables");
		long total = ((Number) database.get("totalBytes")).longValue();
		assertThat(tables).hasSize(AdminDatabaseStatus.TOP_TABLES);
		assertThat(tables).extracting(t -> t.get("name")).doesNotContain("flyway_schema_history");
		List<Long> sizes = tables.stream().map(t -> ((Number) t.get("totalBytes")).longValue()).toList();
		assertThat(sizes).isSortedAccordingTo((a, b) -> Long.compare(b, a)).allMatch(size -> size > 0 && size <= total);

		@SuppressWarnings("unchecked")
		List<Map<String, Object>> cleanup = (List<Map<String, Object>>) database.get("cleanup");
		assertThat(cleanup).extracting(c -> c.get("label"))
				.contains("하루 지난 채팅", "처리하고 30일 지난 오류 신고 사진", "7일 지난 요청 응답", "베팅 없이 하루 지난 공유 판");
		Map<String, Object> chatRun = cleanup.stream().filter(c -> c.get("label").equals("하루 지난 채팅")).findFirst().orElseThrow();
		assertThat(chatRun.get("count")).isEqualTo(2);
		assertThat((String) chatRun.get("at")).endsWith("Z");
	}

	private long signup() throws Exception {
		String login = uniqueLoginId();
		newClient().primeCsrf().post("/api/auth/signup", "{\"loginId\":\"" + login + "\",\"password\":\"correct-horse\",\"nickname\":\"채팅회원\"}")
				.andExpect(status().isCreated());
		return jdbc.sql("SELECT id FROM users WHERE login_id = :login").param("login", login).query(Long.class).single();
	}

	private ApiClient adminClient() throws Exception {
		String login = uniqueLoginId();
		ApiClient client = newClient().primeCsrf();
		client.post("/api/auth/signup", "{\"loginId\":\"" + login + "\",\"password\":\"correct-horse\",\"nickname\":\"관리시험\"}")
				.andExpect(status().isCreated());
		jdbc.sql("UPDATE users SET role = 'ADMIN' WHERE login_id = :login").param("login", login).update();
		return client;
	}
}
