-- 오류 신고(2026-11-03 사용자 지시 "오류신고버튼을 만들어서 그 오류데이터를 저장하게 해놔 관리자페이지에서도 확인 가능하고 너도 확인가능하게").
-- 회원이 화면 아래 "오류 신고"로 남긴 설명과, 브라우저가 그 직전에 모아 둔 화면 오류(최대 20줄)를 함께 저장한다.
-- 관리자는 관리자 화면 "오류 신고" 탭에서 보고 처리 완료로 바꾼다. 개발 도구는 deploy-lightsail.ps1 error-reports로 서버에서 읽는다.
CREATE TABLE error_reports (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id           BIGINT        NOT NULL REFERENCES users (id),
    action_request_id BIGINT        NOT NULL UNIQUE REFERENCES action_requests (id),
    message           VARCHAR(1000) NOT NULL CHECK (length(btrim(message)) BETWEEN 1 AND 1000),
    route             VARCHAR(200)  NOT NULL DEFAULT '',
    user_agent        VARCHAR(300)  NOT NULL DEFAULT '',
    app_version       VARCHAR(60)   NOT NULL DEFAULT '',
    client_errors     JSONB         NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(client_errors) = 'array' AND jsonb_array_length(client_errors) <= 20),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    resolved_by       BIGINT        REFERENCES users (id),
    resolved_at       TIMESTAMPTZ,
    CONSTRAINT error_reports_resolved_set CHECK ((resolved_by IS NULL) = (resolved_at IS NULL))
);
CREATE INDEX error_reports_open ON error_reports (id DESC) WHERE resolved_at IS NULL;
CREATE INDEX error_reports_user ON error_reports (user_id, created_at DESC);
