-- 2026-11-02 로그인 방식 확정(아이디+비밀번호). 비밀번호는 해시만 저장한다.
-- 탈퇴는 삭제가 아니라 비활성화다. 칩 거래 기록이 계정을 참조하므로 아이디도 재사용하지 않는다.
-- 이전의 개발용 사용자(로그인 정보 없음)는 dev_<id> 아이디와 로그인할 수 없는 표식으로 채운다.
-- '!' 접두어는 어떤 비밀번호 인코더 형식({bcrypt} 등)과도 맞지 않아 비교가 항상 실패한다.

ALTER TABLE users
    ADD COLUMN login_id      VARCHAR(20),
    ADD COLUMN password_hash VARCHAR(100),
    ADD COLUMN status        VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN withdrawn_at  TIMESTAMPTZ;

UPDATE users SET login_id = 'dev_' || id, password_hash = '!dev-user-no-login';

ALTER TABLE users
    ALTER COLUMN login_id SET NOT NULL,
    ALTER COLUMN password_hash SET NOT NULL,
    ADD CONSTRAINT users_login_id_unique UNIQUE (login_id),
    ADD CONSTRAINT users_login_id_format CHECK (login_id ~ '^[a-z0-9_]{4,20}$'),
    ADD CONSTRAINT users_password_hash_not_blank CHECK (btrim(password_hash) <> ''),
    ADD CONSTRAINT users_status CHECK (status IN ('ACTIVE', 'WITHDRAWN')),
    ADD CONSTRAINT users_withdrawn_at CHECK ((status = 'WITHDRAWN') = (withdrawn_at IS NOT NULL));
