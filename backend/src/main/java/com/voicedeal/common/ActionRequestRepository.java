package com.voicedeal.common;

import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!skeleton")
public class ActionRequestRepository {

	public record StoredRequest(long id, String actionType, String requestHash, String responseBody) {
	}

	private final JdbcClient jdbc;

	public ActionRequestRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<StoredRequest> find(long userId, UUID requestId) {
		return jdbc.sql("""
				SELECT id, action_type, request_hash, response_body::text AS response_body
				FROM action_requests WHERE user_id = :userId AND request_id = :requestId
				""")
				.param("userId", userId)
				.param("requestId", requestId)
				.query((rs, n) -> new StoredRequest(rs.getLong("id"), rs.getString("action_type"),
						rs.getString("request_hash"), rs.getString("response_body")))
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
