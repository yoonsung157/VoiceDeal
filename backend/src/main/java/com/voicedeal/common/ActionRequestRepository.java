package com.voicedeal.common;

import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class ActionRequestRepository {

	/**
	 * 저장된 응답을 비운 표시. 응답은 끊긴 요청의 결과를 다시 보여 줄 때만 쓰므로 7일 지나면 이것으로 바꾼다
	 * ({@link RecordCleanupService}). 줄은 칩 거래 등이 참조해 지우지 않는다.
	 */
	public static final String EXPIRED = "{\"expired\": true}";

	/** expired면 응답을 비운 오래된 요청이라 responseBody를 다시 보여 줄 수 없다. */
	public record StoredRequest(long id, String actionType, String requestHash, String responseBody, boolean expired) {
	}

	private final JdbcClient jdbc;

	public ActionRequestRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<StoredRequest> find(long userId, UUID requestId) {
		return jdbc.sql("""
				SELECT id, action_type, request_hash, response_body::text AS response_body,
				       response_body = CAST(:expired AS jsonb) AS expired
				FROM action_requests WHERE user_id = :userId AND request_id = :requestId
				""")
				.param("userId", userId)
				.param("requestId", requestId)
				.param("expired", EXPIRED)
				.query((rs, n) -> new StoredRequest(rs.getLong("id"), rs.getString("action_type"),
						rs.getString("request_hash"), rs.getString("response_body"), rs.getBoolean("expired")))
				.optional();
	}

	/** 거래 행이 FK로 참조할 수 있도록 먼저 넣고, 같은 트랜잭션 끝에서 {@link #complete}로 응답을 채운다. */
	public long insert(long userId, UUID requestId, String actionType, String requestHash) {
		return jdbc.sql("""
				INSERT INTO action_requests (user_id, request_id, action_type, request_hash, response_body)
				VALUES (:userId, :requestId, :actionType, :requestHash, '{}'::jsonb)
				RETURNING id
				""")
				.param("userId", userId)
				.param("requestId", requestId)
				.param("actionType", actionType)
				.param("requestHash", requestHash)
				.query(Long.class)
				.single();
	}

	public void complete(long id, String responseJson) {
		jdbc.sql("UPDATE action_requests SET response_body = CAST(:body AS jsonb), completed_at = now() WHERE id = :id")
				.param("body", responseJson)
				.param("id", id)
				.update();
	}
}
