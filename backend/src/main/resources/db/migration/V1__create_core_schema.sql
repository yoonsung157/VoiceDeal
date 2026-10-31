-- 2026-10-30 승인 DB 상세 설계의 8개 테이블.
-- 교차 관계(베팅 참여자와 라운드의 세션 일치, 거래·요청·베팅 사용자 일치)는 잠금된 서버 트랜잭션에서 검사한다.
-- 금융성 기록은 삭제 연쇄를 쓰지 않는다(FK 기본 동작 NO ACTION).

CREATE TABLE users (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    nickname     VARCHAR(30) NOT NULL,
    chip_balance BIGINT      NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT users_nickname_not_blank CHECK (btrim(nickname) <> ''),
    CONSTRAINT users_chip_balance_non_negative CHECK (chip_balance >= 0)
);

CREATE TABLE game_sessions (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    game_type  VARCHAR(20) NOT NULL,
    status     VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_at  TIMESTAMPTZ,
    CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT')),
    CONSTRAINT game_sessions_status CHECK (status IN ('OPEN', 'CLOSED')),
    CONSTRAINT game_sessions_closed_at CHECK ((status = 'OPEN') = (closed_at IS NULL))
);

CREATE TABLE session_players (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    session_id BIGINT      NOT NULL REFERENCES game_sessions (id),
    user_id    BIGINT      NOT NULL REFERENCES users (id),
    seat_no    SMALLINT    NOT NULL,
    joined_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    left_at    TIMESTAMPTZ,
    CONSTRAINT session_players_seat_positive CHECK (seat_no > 0)
);
CREATE UNIQUE INDEX session_players_active_user ON session_players (session_id, user_id) WHERE left_at IS NULL;
CREATE UNIQUE INDEX session_players_active_seat ON session_players (session_id, seat_no) WHERE left_at IS NULL;
CREATE INDEX session_players_user_session ON session_players (user_id, session_id);

CREATE TABLE game_rounds (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    session_id     BIGINT      NOT NULL REFERENCES game_sessions (id),
    round_no       INTEGER     NOT NULL,
    status         VARCHAR(20) NOT NULL,
    version        BIGINT      NOT NULL DEFAULT 0,
    rules_snapshot JSONB       NOT NULL,
    started_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    settled_at     TIMESTAMPTZ,
    CONSTRAINT game_rounds_session_round UNIQUE (session_id, round_no),
    CONSTRAINT game_rounds_round_no_positive CHECK (round_no > 0),
    CONSTRAINT game_rounds_version_non_negative CHECK (version >= 0),
    CONSTRAINT game_rounds_status CHECK (status IN ('IN_PROGRESS', 'SETTLED', 'VOID')),
    CONSTRAINT game_rounds_settled_at CHECK ((status = 'IN_PROGRESS') = (settled_at IS NULL)),
    CONSTRAINT game_rounds_rules_snapshot_object CHECK (jsonb_typeof(rules_snapshot) = 'object')
);
-- (session_id, round_no) 고유 인덱스와 별개로 상태별 조회에 사용한다.
CREATE INDEX game_rounds_session_status ON game_rounds (session_id, status);

-- 금액 범위·단위와 (round_id, session_player_id) 고유 제약은 바카라 전용이다. 블랙잭 추가 시 분리한다.
CREATE TABLE bets (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    round_id          BIGINT      NOT NULL REFERENCES game_rounds (id),
    session_player_id BIGINT      NOT NULL REFERENCES session_players (id),
    target            VARCHAR(20) NOT NULL,
    stake_amount      BIGINT      NOT NULL,
    payout_amount     BIGINT,
    status            VARCHAR(20) NOT NULL,
    outcome           VARCHAR(20),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    settled_at        TIMESTAMPTZ,
    CONSTRAINT bets_round_player UNIQUE (round_id, session_player_id),
    CONSTRAINT bets_target CHECK (target IN ('PLAYER', 'BANKER', 'TIE')),
    CONSTRAINT bets_stake_amount CHECK (stake_amount BETWEEN 100 AND 10000 AND stake_amount % 100 = 0),
    CONSTRAINT bets_payout_non_negative CHECK (payout_amount >= 0),
    CONSTRAINT bets_status CHECK (status IN ('ACCEPTED', 'SETTLED', 'REFUNDED')),
    CONSTRAINT bets_status_outcome CHECK (
        (status = 'ACCEPTED' AND outcome IS NULL AND payout_amount IS NULL AND settled_at IS NULL)
        OR (status = 'SETTLED' AND outcome IN ('WIN', 'LOSE', 'PUSH') AND payout_amount IS NOT NULL AND settled_at IS NOT NULL)
        OR (status = 'REFUNDED' AND outcome = 'VOID' AND payout_amount IS NOT NULL AND settled_at IS NOT NULL)
    )
);
CREATE INDEX bets_session_player_created ON bets (session_player_id, created_at);

-- 점수와 승리 대상의 실제 일치는 서버 규칙과 테스트로 검증한다.
CREATE TABLE baccarat_results (
    round_id     BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    player_cards JSONB       NOT NULL,
    banker_cards JSONB       NOT NULL,
    player_score SMALLINT    NOT NULL,
    banker_score SMALLINT    NOT NULL,
    winner       VARCHAR(10) NOT NULL,
    CONSTRAINT baccarat_results_player_cards CHECK (jsonb_typeof(player_cards) = 'array' AND jsonb_array_length(player_cards) BETWEEN 2 AND 3),
    CONSTRAINT baccarat_results_banker_cards CHECK (jsonb_typeof(banker_cards) = 'array' AND jsonb_array_length(banker_cards) BETWEEN 2 AND 3),
    CONSTRAINT baccarat_results_player_score CHECK (player_score BETWEEN 0 AND 9),
    CONSTRAINT baccarat_results_banker_score CHECK (banker_score BETWEEN 0 AND 9),
    CONSTRAINT baccarat_results_winner CHECK (winner IN ('PLAYER', 'BANKER', 'TIE'))
);

-- 성공 완료한 요청만 기록한다. 검증 실패는 변경 없이 반환한다.
CREATE TABLE action_requests (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id       BIGINT      NOT NULL REFERENCES users (id),
    request_id    UUID        NOT NULL,
    action_type   VARCHAR(30) NOT NULL,
    request_hash  VARCHAR(64) NOT NULL,
    response_body JSONB       NOT NULL,
    completed_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT action_requests_user_request UNIQUE (user_id, request_id),
    CONSTRAINT action_requests_request_hash CHECK (request_hash ~ '^[0-9a-f]{64}$')
);
CREATE INDEX action_requests_user_completed ON action_requests (user_id, completed_at);

CREATE TABLE chip_transactions (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id           BIGINT      NOT NULL REFERENCES users (id),
    action_request_id BIGINT      NOT NULL REFERENCES action_requests (id),
    bet_id            BIGINT      REFERENCES bets (id),
    type              VARCHAR(30) NOT NULL,
    amount            BIGINT      NOT NULL,
    balance_after     BIGINT      NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chip_transactions_type CHECK (type IN ('INITIAL_GRANT', 'TOP_UP', 'BET_DEBIT', 'SETTLEMENT', 'REFUND')),
    CONSTRAINT chip_transactions_amount_sign CHECK (CASE WHEN type = 'BET_DEBIT' THEN amount < 0 ELSE amount > 0 END),
    CONSTRAINT chip_transactions_balance_after_non_negative CHECK (balance_after >= 0),
    CONSTRAINT chip_transactions_bet_required CHECK ((type IN ('INITIAL_GRANT', 'TOP_UP')) = (bet_id IS NULL)),
    -- 초기 단일 베팅 액션 기준. 블랙잭 분할 정산 도입 시 재검토한다.
    CONSTRAINT chip_transactions_request_type UNIQUE (action_request_id, type)
);
CREATE UNIQUE INDEX chip_transactions_single_initial_grant ON chip_transactions (user_id) WHERE type = 'INITIAL_GRANT';
CREATE UNIQUE INDEX chip_transactions_single_bet_debit ON chip_transactions (bet_id) WHERE type = 'BET_DEBIT';
CREATE UNIQUE INDEX chip_transactions_single_bet_resolution ON chip_transactions (bet_id) WHERE type IN ('SETTLEMENT', 'REFUND');
CREATE INDEX chip_transactions_user_created ON chip_transactions (user_id, created_at, id);
