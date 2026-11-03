-- 열네 번째 게임 너구리 경주 추가(2026-11-03 사용자 결정: 너구리 3마리, 모두가 보는 공유 판, 1등 한 마리에만 건다, 맞히면 2.9배).
-- 크래시(V32)처럼 테이블 하나가 game_sessions 한 줄, 처음 건 사람마다 session_players 한 줄, 한 사람 한 판에 bets 한 줄
-- (대상 RR_1·RR_2·RR_3, 100칩 이상 100칩 단위)이다. 서버가 판을 계속 진행한다: 베팅(15초) → 경주(RUNNING) → 결과 보여 주기 → 다음 판.
-- V37은 다른 세션(기록 정리)에 남겨 두었다. 제약은 V32까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO',
                                                                 'VIDEO_POKER', 'DRAGON_TIGER', 'RACCOON_HUNT', 'ULTIMATE_HOLDEM',
                                                                 'HOLDEM', 'HILO', 'CRASH', 'RACCOON_RACE'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE', 'VIDEO_POKER', 'DT_DRAGON', 'DT_TIGER', 'DT_TIE', 'DT_SUITED_TIE',
                   'RH_CAVE_1', 'RH_CAVE_2', 'RH_CAVE_3', 'UTH_ANTE', 'UTH_BLIND', 'UTH_PLAY', 'UTH_TRIPS', 'HOLDEM',
                   'HILO', 'CRASH', 'RR_1', 'RR_2', 'RR_3')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$');

-- 경주 테이블은 하나뿐이다.
CREATE TABLE raccoon_race_table (
    id            SMALLINT    PRIMARY KEY DEFAULT 1,
    session_id    BIGINT      NOT NULL UNIQUE REFERENCES game_sessions (id),
    -- IDLE: 쉬는 중, BETTING: 베팅 받는 중, RUNNING: 달리는 중, SHOWING: 결과를 보여 주는 중.
    phase         VARCHAR(10) NOT NULL,
    round_id      BIGINT      REFERENCES game_rounds (id),
    -- BETTING이면 베팅 마감, RUNNING이면 경주가 끝나는 시각, SHOWING이면 다음 판으로 넘어갈 시각.
    phase_ends_at TIMESTAMPTZ,
    CONSTRAINT raccoon_race_table_single CHECK (id = 1),
    CONSTRAINT raccoon_race_table_phase CHECK (phase IN ('IDLE', 'BETTING', 'RUNNING', 'SHOWING')),
    CONSTRAINT raccoon_race_table_phase_ends_at CHECK ((phase <> 'IDLE') = (phase_ends_at IS NOT NULL)),
    CONSTRAINT raccoon_race_table_round CHECK (phase = 'IDLE' OR round_id IS NOT NULL)
);

-- 판마다 1등(1~3)과 너구리마다 구간 통과 시각(출발 뒤 ms, 8구간, 마지막이 도착). 판을 열 때 서버가 정하고 출발 전에는 내보내지 않는다.
CREATE TABLE raccoon_race_rounds (
    round_id    BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    winner      SMALLINT    NOT NULL,
    splits      JSONB       NOT NULL,
    started_at  TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    CONSTRAINT raccoon_race_rounds_winner CHECK (winner BETWEEN 1 AND 3),
    CONSTRAINT raccoon_race_rounds_order CHECK (finished_at IS NULL OR started_at IS NOT NULL)
);
CREATE INDEX raccoon_race_rounds_finished ON raccoon_race_rounds (round_id) WHERE finished_at IS NOT NULL;

WITH race AS (INSERT INTO game_sessions (game_type, status) VALUES ('RACCOON_RACE', 'OPEN') RETURNING id)
INSERT INTO raccoon_race_table (session_id, phase) SELECT id, 'IDLE' FROM race;
