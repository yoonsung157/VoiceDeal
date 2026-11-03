-- 문의 답변 없이 닫기(2026-11-03 사용자 지시 "문의에서 답변 무시도 추가해줘").
-- 관리자가 답할 필요 없는 문의를 닫으면 답변 대기에서 빠지고, 회원의 답변 대기 개수(최대 3개)에도 세지 않는다.
-- 닫은 문의도 나중에 다시 열거나 답할 수 있다. 답하면 닫힘 표시를 지운다(답변과 닫힘은 함께 있을 수 없다).
ALTER TABLE inquiries
    ADD COLUMN ignored_by BIGINT REFERENCES users (id),
    ADD COLUMN ignored_at TIMESTAMPTZ,
    ADD CONSTRAINT inquiries_ignore_set CHECK ((ignored_by IS NULL) = (ignored_at IS NULL)),
    ADD CONSTRAINT inquiries_answer_or_ignore CHECK (answer IS NULL OR ignored_at IS NULL);

DROP INDEX inquiries_open;
CREATE INDEX inquiries_open ON inquiries (id DESC) WHERE answer IS NULL AND ignored_at IS NULL;
