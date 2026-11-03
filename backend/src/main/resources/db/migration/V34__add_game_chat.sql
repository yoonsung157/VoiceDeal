-- 게임 화면 채팅(2026-11-03 사용자 지시 "각 게임들마다 왼쪽에 고정되는 채팅 아이콘 ... 채팅 가능하게").
-- 채널은 게임 주소 이름(baccarat, crash 등)이고, 방이 있는 게임(세븐 포커·홀덤·하이로우)은 방마다 따로(seven-poker/12)다.
-- 화면은 채널의 최근 50개만 읽는다. 관리자가 지운 메시지는 deleted_at을 남기고 보이지 않게 한다.
CREATE TABLE chat_messages (
    id         BIGSERIAL    PRIMARY KEY,
    channel    VARCHAR(40)  NOT NULL,
    user_id    BIGINT       NOT NULL REFERENCES users (id),
    body       VARCHAR(200) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at TIMESTAMPTZ,
    deleted_by BIGINT       REFERENCES users (id),
    CONSTRAINT chat_messages_channel CHECK (channel ~ '^[a-z]+(-[a-z]+)*(/[0-9]{1,15})?$'),
    CONSTRAINT chat_messages_body CHECK (btrim(body) <> '' AND char_length(body) <= 200),
    CONSTRAINT chat_messages_deleted CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE INDEX chat_messages_channel_id ON chat_messages (channel, id DESC);
CREATE INDEX chat_messages_user_id ON chat_messages (user_id, id DESC);
