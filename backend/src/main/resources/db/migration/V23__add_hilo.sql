-- 하이로우 추가(2026-11-03 사용자 결정: 세븐 포커와 같은 진행 + 히든 베팅 뒤 하이·로우·스윙 선언).
-- 세븐 포커(V4)와 같은 구조다: 방 하나가 game_sessions 하나, 좌석이 session_players, 한 판이 game_rounds다.
-- 칩은 잔액에서 바로 쓴다: 앤티·베팅마다 POT_DEBIT, 받지 않은 베팅은 POT_RETURN, 팟 지급은 SETTLEMENT.
-- 한 판에 한 사람당 bets 행 하나(대상 HILO, 앤티 100칩부터)를 두고 낸 칩을 stake_amount에 더해 간다.
-- 텍사스 홀덤(V20) 다음으로 게임 제약을 바꾸는 번호이며 제약은 V22까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO',
                                                                 'VIDEO_POKER', 'DRAGON_TIGER', 'RACCOON_HUNT', 'ULTIMATE_HOLDEM',
                                                                 'HOLDEM', 'HILO'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    DROP CONSTRAINT bets_stake_amount,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE', 'VIDEO_POKER', 'DT_DRAGON', 'DT_TIGER', 'DT_TIE', 'DT_SUITED_TIE',
                   'RH_CAVE_1', 'RH_CAVE_2', 'RH_CAVE_3', 'UTH_ANTE', 'UTH_BLIND', 'UTH_PLAY', 'UTH_TRIPS', 'HOLDEM',
                   'HILO')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$'),
    ADD CONSTRAINT bets_stake_amount CHECK (
        CASE
            WHEN target = 'INSURANCE' THEN stake_amount BETWEEN 50 AND 5000 AND stake_amount % 50 = 0
            WHEN target IN ('SEVEN_POKER', 'HILO') THEN stake_amount >= 100
            WHEN target = 'HOLDEM' THEN stake_amount >= 0
            ELSE stake_amount BETWEEN 100 AND 10000 AND stake_amount % 100 = 0
        END);

CREATE TABLE hilo_rooms (
    session_id   BIGINT      PRIMARY KEY REFERENCES game_sessions (id),
    name         VARCHAR(30) NOT NULL,
    host_user_id BIGINT      NOT NULL REFERENCES users (id),
    -- 판이 끝나고 다음 판을 자동으로 시작할 시각. 기다리는 판이 없으면 NULL이다.
    next_hand_at TIMESTAMPTZ,
    CONSTRAINT hilo_rooms_name_not_blank CHECK (btrim(name) <> '')
);
CREATE INDEX hilo_rooms_next_hand ON hilo_rooms (next_hand_at) WHERE next_hand_at IS NOT NULL;

CREATE TABLE hilo_seats (
    session_player_id BIGINT      PRIMARY KEY REFERENCES session_players (id),
    away_since        TIMESTAMPTZ,
    leave_after_hand  BOOLEAN     NOT NULL DEFAULT false
);

-- 진행 중인 판의 서버 전용 상태(엔진 상태·남은 덱·숨은 카드·선언 포함). 응답에는 보는 사람에게 보이는 부분만 내보낸다.
CREATE TABLE hilo_rounds (
    round_id    BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    phase       VARCHAR(20) NOT NULL,
    state       JSONB       NOT NULL,
    -- 지금 차례(초이스·선언은 모두)의 마감 시각. 서버가 1초마다 지난 판을 시간 초과로 처리한다.
    deadline_at TIMESTAMPTZ,
    CONSTRAINT hilo_rounds_phase CHECK (phase IN ('CHOICE', 'BETTING', 'DECLARE', 'SETTLED')),
    CONSTRAINT hilo_rounds_state_object CHECK (jsonb_typeof(state) = 'object'),
    CONSTRAINT hilo_rounds_deadline CHECK ((phase = 'SETTLED') = (deadline_at IS NULL))
);
CREATE INDEX hilo_rounds_deadline_at ON hilo_rounds (deadline_at) WHERE deadline_at IS NOT NULL;

-- 정산된 팟(메인 1, 사이드 2~). amount는 수수료를 떼기 전 금액이다. 받은 사람과 몫은 hilo_pot_winners(하이·로우·전부)에 있다.
CREATE TABLE hilo_pots (
    round_id BIGINT   NOT NULL REFERENCES game_rounds (id),
    pot_no   SMALLINT NOT NULL,
    amount   BIGINT   NOT NULL,
    fee      BIGINT   NOT NULL,
    PRIMARY KEY (round_id, pot_no),
    CONSTRAINT hilo_pots_pot_no_positive CHECK (pot_no > 0),
    CONSTRAINT hilo_pots_amount_positive CHECK (amount > 0),
    CONSTRAINT hilo_pots_fee_range CHECK (fee >= 0 AND fee <= amount)
);

CREATE TABLE hilo_pot_winners (
    round_id          BIGINT      NOT NULL,
    pot_no            SMALLINT    NOT NULL,
    session_player_id BIGINT      NOT NULL REFERENCES session_players (id),
    side              VARCHAR(10) NOT NULL,
    share             BIGINT      NOT NULL,
    PRIMARY KEY (round_id, pot_no, session_player_id, side),
    FOREIGN KEY (round_id, pot_no) REFERENCES hilo_pots (round_id, pot_no),
    CONSTRAINT hilo_pot_winners_side CHECK (side IN ('HIGH', 'LOW', 'ALL')),
    CONSTRAINT hilo_pot_winners_share_non_negative CHECK (share >= 0)
);
