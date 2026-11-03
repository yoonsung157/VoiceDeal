-- 관리자가 회원에게 그날(한국 시간)만 무료 충전 횟수를 더 준다(2026-11-03 사용자 결정).
-- 그날 한도 = 기본 4번 + 그날 받은 extra 합. 다음 날 0시에는 기본 4번으로 돌아간다.
CREATE TABLE admin_top_up_grants (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admin_user_id BIGINT NOT NULL REFERENCES users(id),
    target_user_id BIGINT NOT NULL REFERENCES users(id),
    action_request_id BIGINT NOT NULL UNIQUE REFERENCES action_requests(id),
    grant_day DATE NOT NULL,
    extra INT NOT NULL CHECK (extra BETWEEN 1 AND 20),
    reason VARCHAR(300) NOT NULL CHECK (length(btrim(reason)) BETWEEN 5 AND 300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX admin_top_up_grants_target_day ON admin_top_up_grants(target_user_id, grant_day);
