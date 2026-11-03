-- 쌓이는 기록 정리(2026-11-03 사용자 결정). 7일 지난 요청 응답을 비우는 정리 작업이 아직 비우지 않은 줄만 빨리 찾게 한다.
-- 비운 줄은 이 인덱스에서 빠지므로 인덱스는 최근 7일치 정도로 작게 유지된다.
CREATE INDEX action_requests_reply_kept ON action_requests (completed_at) WHERE response_body <> '{"expired": true}'::jsonb;
