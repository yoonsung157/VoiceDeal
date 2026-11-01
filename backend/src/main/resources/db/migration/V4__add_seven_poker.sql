-- 세븐 포커 멀티플레이 추가(2026-11-01 승인).
-- 방 하나가 game_sessions 하나, 좌석이 session_players, 한 판이 game_rounds다.
-- 칩은 잔액에서 바로 쓴다: 앤티·베팅마다 POT_DEBIT, 받지 않은 베팅은 POT_RETURN, 팟 지급은 SETTLEMENT.
-- 한 판에 한 사람당 bets 행 하나(대상 SEVEN_POKER)를 두고 낸 칩을 stake_amount에 더해 간다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER'));

-- 올인과 수수료로 잔액이 100 단위가 아닐 수 있어 세븐 포커만 앤티 이상·단위 없음이다.
ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    DROP CONSTRAINT bets_stake_amount,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER')),
    ADD CONSTRAINT bets_stake_amount CHECK (
        CASE
            WHEN target = 'INSURANCE' THEN stake_amount BETWEEN 50 AND 5000 AND stake_amount % 50 = 0
            WHEN target = 'SEVEN_POKER' THEN stake_amount >= 100
            ELSE stake_amount BETWEEN 100 AND 10000 AND stake_amount % 100 = 0
        END);

-- POT_DEBIT은 한 베팅에 여러 번(행동마다) 생긴다. 요청당 한 번은 기존 (요청, 유형, 베팅) 고유 제약이 지킨다.
ALTER TABLE chip_transactions
    DROP CONSTRAINT chip_transactions_type,
    DROP CONSTRAINT chip_transactions_amount_sign,
    ADD CONSTRAINT chip_transactions_type CHECK (
        type IN ('INITIAL_GRANT', 'TOP_UP', 'BET_DEBIT', 'SETTLEMENT', 'REFUND', 'POT_DEBIT', 'POT_RETURN')),
    ADD CONSTRAINT chip_transactions_amount_sign CHECK (
        CASE WHEN type IN ('BET_DEBIT', 'POT_DEBIT') THEN amount < 0 ELSE amount > 0 END);
CREATE UNIQUE INDEX chip_transactions_single_pot_return ON chip_transactions (bet_id) WHERE type = 'POT_RETURN';

CREATE TABLE seven_poker_rooms (
    session_id   BIGINT      PRIMARY KEY REFERENCES game_sessions (id),
    name         VARCHAR(30) NOT NULL,
    host_user_id BIGINT      NOT NULL REFERENCES users (id),
    -- 판이 끝나고 다음 판을 자동으로 시작할 시각. 기다리는 판이 없으면 NULL이다.
    next_hand_at TIMESTAMPTZ,
    CONSTRAINT seven_poker_rooms_name_not_blank CHECK (btrim(name) <> '')
);
CREATE INDEX seven_poker_rooms_next_hand ON seven_poker_rooms (next_hand_at) WHERE next_hand_at IS NOT NULL;

CREATE TABLE seven_poker_seats (
    session_player_id BIGINT      PRIMARY KEY REFERENCES session_players (id),
    -- 연결이 끊긴 채 판이 끝난 시각. 다음 판까지 돌아오지 않으면 내보낸다.
    away_since        TIMESTAMPTZ,
    -- 판 도중 나가기를 누르면 판이 끝날 때 자리를 비운다.
    leave_after_hand  BOOLEAN     NOT NULL DEFAULT false
);

-- 진행 중인 판의 서버 전용 상태(엔진 상태·남은 덱·숨은 카드 포함). 응답에는 보는 사람에게 보이는 부분만 내보낸다.
CREATE TABLE seven_poker_rounds (
    round_id    BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    phase       VARCHAR(20) NOT NULL,
    state       JSONB       NOT NULL,
    -- 지금 차례(초이스는 모두)의 마감 시각. 서버가 1초마다 지난 판을 시간 초과로 처리한다.
    deadline_at TIMESTAMPTZ,
    CONSTRAINT seven_poker_rounds_phase CHECK (phase IN ('CHOICE', 'BETTING', 'SETTLED')),
    CONSTRAINT seven_poker_rounds_state_object CHECK (jsonb_typeof(state) = 'object'),
    CONSTRAINT seven_poker_rounds_deadline CHECK ((phase = 'SETTLED') = (deadline_at IS NULL))
);
CREATE INDEX seven_poker_rounds_deadline_at ON seven_poker_rounds (deadline_at) WHERE deadline_at IS NOT NULL;

-- 정산된 팟(메인 1, 사이드 2~). amount는 수수료를 떼기 전, 이긴 사람은 amount - fee를 받는다.
CREATE TABLE seven_poker_pots (
    round_id         BIGINT   NOT NULL REFERENCES game_rounds (id),
    pot_no           SMALLINT NOT NULL,
    amount           BIGINT   NOT NULL,
    fee              BIGINT   NOT NULL,
    winner_player_id BIGINT   NOT NULL REFERENCES session_players (id),
    PRIMARY KEY (round_id, pot_no),
    CONSTRAINT seven_poker_pots_pot_no_positive CHECK (pot_no > 0),
    CONSTRAINT seven_poker_pots_amount_positive CHECK (amount > 0),
    CONSTRAINT seven_poker_pots_fee_range CHECK (fee >= 0 AND fee <= amount)
);
