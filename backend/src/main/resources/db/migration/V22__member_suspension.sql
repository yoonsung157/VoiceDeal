-- 관리자 회원 정지·탈퇴 처리(2026-11-03 사용자 지시 "회원 정지, 탈퇴 기능도 만들어줘").
-- 정지(SUSPENDED)는 로그인할 수 없고 쓰던 세션도 끝나며, 관리자가 풀면 다시 ACTIVE가 된다. 탈퇴(WITHDRAWN)는 되돌리지 않는다.
-- 누가 언제 왜 바꿨는지는 admin_status_audits에 남긴다.
ALTER TABLE users
    DROP CONSTRAINT users_status,
    ADD CONSTRAINT users_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'WITHDRAWN')),
    ADD COLUMN suspended_at TIMESTAMPTZ,
    ADD CONSTRAINT users_suspended_at CHECK ((status = 'SUSPENDED') = (suspended_at IS NOT NULL));

CREATE TABLE admin_status_audits (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admin_user_id     BIGINT       NOT NULL REFERENCES users (id),
    target_user_id    BIGINT       NOT NULL REFERENCES users (id),
    action_request_id BIGINT       NOT NULL UNIQUE REFERENCES action_requests (id),
    status_before     VARCHAR(20)  NOT NULL,
    status_after      VARCHAR(20)  NOT NULL CHECK (status_after IN ('ACTIVE', 'SUSPENDED', 'WITHDRAWN')),
    reason            VARCHAR(300) NOT NULL CHECK (length(btrim(reason)) BETWEEN 5 AND 300),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT admin_status_audits_changed CHECK (status_before <> status_after)
);
CREATE INDEX admin_status_audits_target ON admin_status_audits (target_user_id, id DESC);
