-- 같은 IP에서 하루에 계정 하나만 만들게 가입한 주소를 남긴다(IPv6는 /64 대역). 그 전 계정과 개발용 사용자는 NULL.
ALTER TABLE users ADD COLUMN signup_ip TEXT;
CREATE INDEX users_signup_ip_created ON users (signup_ip, created_at) WHERE signup_ip IS NOT NULL;
