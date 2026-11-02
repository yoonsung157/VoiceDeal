-- 회원이 메시지함에서 지운 메시지. 관리자 발송 기록(읽음·받기 통계)과 칩 거래 연결은 남기고 회원 목록에서만 숨긴다.
-- 받지 않은 칩이 붙은 메시지는 지우지 않는다(서비스에서 거른다).
ALTER TABLE user_messages ADD COLUMN deleted_at TIMESTAMPTZ;
