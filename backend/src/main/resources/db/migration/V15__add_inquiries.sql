-- 회원 문의(2026-11-03 사용자 지시). 회원이 마이페이지에서 남기고 관리자가 관리자 화면 문의함에서 답한다.
-- 답하면 그 회원에게 칩 없는 관리자 메시지도 보내 상단 메시지함에서 알 수 있게 한다(답변을 고치면 한 번 더 보낸다).
-- 비디오 포커(V13)·드래곤 타이거(V14)가 먼저 번호를 잡아 V15다. 그 둘이 main에 합쳐진 뒤 합친다(순서가 바뀌면 Flyway 검증이 멈춤).
CREATE TABLE inquiries (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id           BIGINT        NOT NULL REFERENCES users (id),
    action_request_id BIGINT        NOT NULL UNIQUE REFERENCES action_requests (id),
    title             VARCHAR(60)   NOT NULL CHECK (length(btrim(title)) BETWEEN 1 AND 60),
    body              VARCHAR(1000) NOT NULL CHECK (length(btrim(body)) BETWEEN 1 AND 1000),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    answer            VARCHAR(1000) CHECK (answer IS NULL OR length(btrim(answer)) BETWEEN 1 AND 1000),
    answered_by       BIGINT        REFERENCES users (id),
    answered_at       TIMESTAMPTZ,
    CONSTRAINT inquiries_answer_set CHECK ((answer IS NULL) = (answered_by IS NULL) AND (answer IS NULL) = (answered_at IS NULL))
);
CREATE INDEX inquiries_user ON inquiries (user_id, id DESC);
CREATE INDEX inquiries_open ON inquiries (id DESC) WHERE answer IS NULL;
