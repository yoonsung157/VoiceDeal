-- 멀티 텍사스 홀덤 추가(2026-11-03 사용자 결정: 노리밋, 2~6명, 블라인드 50/100).
-- 세븐 포커(V4)와 같은 구조다: 방 하나가 game_sessions 하나, 좌석이 session_players, 한 판이 game_rounds다.
-- 칩은 잔액에서 바로 쓴다: 블라인드·베팅마다 POT_DEBIT, 받지 않은 베팅은 POT_RETURN, 팟 지급은 SETTLEMENT.
-- 한 판에 한 사람당 bets 행 하나(대상 HOLDEM)를 두고 낸 칩을 stake_amount에 더해 간다. 블라인드를 내지 않은 사람은 0에서 시작한다.
-- 얼티밋 홀덤(V19) 다음 번호이며 제약은 V19까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO',
                                                                 'VIDEO_POKER', 'DRAGON_TIGER', 'RACCOON_HUNT', 'ULTIMATE_HOLDEM',
                                                                 'HOLDEM'));

-- 홀덤은 블라인드를 내지 않은 사람의 행이 0칩에서 시작하고, 50칩 단위·올인으로 단위가 어긋날 수 있어 0 이상만 검사한다.
ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    DROP CONSTRAINT bets_stake_amount,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE', 'VIDEO_POKER', 'DT_DRAGON', 'DT_TIGER', 'DT_TIE', 'DT_SUITED_TIE',
                   'RH_CAVE_1', 'RH_CAVE_2', 'RH_CAVE_3', 'UTH_ANTE', 'UTH_BLIND', 'UTH_PLAY', 'UTH_TRIPS', 'HOLDEM')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$'),
    ADD CONSTRAINT bets_stake_amount CHECK (
        CASE
            WHEN target = 'INSURANCE' THEN stake_amount BETWEEN 50 AND 5000 AND stake_amount % 50 = 0
            WHEN target = 'SEVEN_POKER' THEN stake_amount >= 100
            WHEN target = 'HOLDEM' THEN stake_amount >= 0
            ELSE stake_amount BETWEEN 100 AND 10000 AND stake_amount % 100 = 0
        END);

CREATE TABLE holdem_rooms (
    session_id     BIGINT      PRIMARY KEY REFERENCES game_sessions (id),
    name           VARCHAR(30) NOT NULL,
    host_user_id   BIGINT      NOT NULL REFERENCES users (id),
    -- 판이 끝나고 다음 판을 자동으로 시작할 시각. 기다리는 판이 없으면 NULL이다.
    next_hand_at   TIMESTAMPTZ,
    -- 지난 판의 딜러 버튼 좌석 번호. 다음 판은 그다음 좌석의 사람에게 넘긴다.
    button_seat_no SMALLINT,
    CONSTRAINT holdem_rooms_name_not_blank CHECK (btrim(name) <> '')
);
CREATE INDEX holdem_rooms_next_hand ON holdem_rooms (next_hand_at) WHERE next_hand_at IS NOT NULL;

CREATE TABLE holdem_seats (
    session_player_id BIGINT      PRIMARY KEY REFERENCES session_players (id),
    -- 연결이 끊긴 채(시간 초과) 판이 끝난 시각. 다음 판까지 돌아오지 않으면 내보낸다.
    away_since        TIMESTAMPTZ,
    -- 판 도중 나가기를 누르면 판이 끝날 때 자리를 비운다.
    leave_after_hand  BOOLEAN     NOT NULL DEFAULT false
);

-- 진행 중인 판의 서버 전용 상태(엔진 상태·남은 덱·홀 카드 포함). 응답에는 보는 사람에게 보이는 부분만 내보낸다.
CREATE TABLE holdem_rounds (
    round_id    BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    phase       VARCHAR(20) NOT NULL,
    state       JSONB       NOT NULL,
    -- 지금 차례의 마감 시각. 서버가 1초마다 지난 판을 시간 초과로 처리한다.
    deadline_at TIMESTAMPTZ,
    CONSTRAINT holdem_rounds_phase CHECK (phase IN ('BETTING', 'SETTLED')),
    CONSTRAINT holdem_rounds_state_object CHECK (jsonb_typeof(state) = 'object'),
    CONSTRAINT holdem_rounds_deadline CHECK ((phase = 'SETTLED') = (deadline_at IS NULL))
);
CREATE INDEX holdem_rounds_deadline_at ON holdem_rounds (deadline_at) WHERE deadline_at IS NOT NULL;

-- 정산된 팟(메인 1, 사이드 2~). amount는 수수료를 떼기 전 금액이다. 받은 사람은 holdem_pot_winners에 있고 무승부면 나눠 받는다.
CREATE TABLE holdem_pots (
    round_id BIGINT   NOT NULL REFERENCES game_rounds (id),
    pot_no   SMALLINT NOT NULL,
    amount   BIGINT   NOT NULL,
    fee      BIGINT   NOT NULL,
    PRIMARY KEY (round_id, pot_no),
    CONSTRAINT holdem_pots_pot_no_positive CHECK (pot_no > 0),
    CONSTRAINT holdem_pots_amount_positive CHECK (amount > 0),
    CONSTRAINT holdem_pots_fee_range CHECK (fee >= 0 AND fee <= amount)
);

CREATE TABLE holdem_pot_winners (
    round_id          BIGINT   NOT NULL,
    pot_no            SMALLINT NOT NULL,
    session_player_id BIGINT   NOT NULL REFERENCES session_players (id),
    share             BIGINT   NOT NULL,
    PRIMARY KEY (round_id, pot_no, session_player_id),
    FOREIGN KEY (round_id, pot_no) REFERENCES holdem_pots (round_id, pot_no),
    CONSTRAINT holdem_pot_winners_share_non_negative CHECK (share >= 0)
);
