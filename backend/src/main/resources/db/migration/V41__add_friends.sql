-- 친구(2026-11-05 사용자 지시 "친구기능 하자"): 요청·수락·목록·접속 중·지금 앉은 멀티 방, 그리고 친구에게 멀티 게임 같이 하기 초대.

-- 접속 중 표시용 마지막 활동 시각. 화면이 15초마다 보내는 친구 확인 요청으로 갱신한다(30초에 한 번만 쓴다).
ALTER TABLE users ADD COLUMN last_seen_at TIMESTAMPTZ;

-- 두 회원 사이의 친구 관계는 한 줄이다(작은 id가 user_low). 요청 중이면 PENDING, 받으면 ACCEPTED.
-- 거절·요청 취소·친구 삭제는 줄을 지운다(다시 요청할 수 있다).
CREATE TABLE friendships (
    user_low     BIGINT      NOT NULL REFERENCES users (id),
    user_high    BIGINT      NOT NULL REFERENCES users (id),
    requester_id BIGINT      NOT NULL REFERENCES users (id),
    status       VARCHAR(10) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    accepted_at  TIMESTAMPTZ,
    PRIMARY KEY (user_low, user_high),
    CONSTRAINT friendships_order CHECK (user_low < user_high),
    CONSTRAINT friendships_requester CHECK (requester_id IN (user_low, user_high)),
    CONSTRAINT friendships_status CHECK (status IN ('PENDING', 'ACCEPTED')),
    CONSTRAINT friendships_accepted_at CHECK ((status = 'ACCEPTED') = (accepted_at IS NOT NULL))
);
CREATE INDEX friendships_user_high ON friendships (user_high);

-- 친구에게 보내는 멀티 게임 초대. 받으면 서버가 방을 만들어(보낸 사람이 방장) 둘을 앉히고 room_id를 남긴다.
-- 같은 두 사람 사이에는 보낸 쪽 기준으로 기다리는 초대가 하나뿐이다. 하루 지난 초대는 기록 정리가 지운다.
CREATE TABLE game_invites (
    id           BIGSERIAL   PRIMARY KEY,
    from_user_id BIGINT      NOT NULL REFERENCES users (id),
    to_user_id   BIGINT      NOT NULL REFERENCES users (id),
    game_type    VARCHAR(20) NOT NULL,
    status       VARCHAR(10) NOT NULL DEFAULT 'PENDING',
    room_id      BIGINT      REFERENCES game_sessions (id),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at   TIMESTAMPTZ NOT NULL,
    responded_at TIMESTAMPTZ,
    CONSTRAINT game_invites_pair CHECK (from_user_id <> to_user_id),
    CONSTRAINT game_invites_game CHECK (game_type IN ('SEVEN_POKER', 'HILO', 'HOLDEM')),
    CONSTRAINT game_invites_status CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELLED')),
    CONSTRAINT game_invites_room CHECK ((status = 'ACCEPTED') = (room_id IS NOT NULL))
);
CREATE UNIQUE INDEX game_invites_one_pending ON game_invites (from_user_id, to_user_id) WHERE status = 'PENDING';
CREATE INDEX game_invites_to_pending ON game_invites (to_user_id) WHERE status = 'PENDING';
CREATE INDEX game_invites_from_recent ON game_invites (from_user_id, responded_at);
CREATE INDEX game_invites_created ON game_invites (created_at);
