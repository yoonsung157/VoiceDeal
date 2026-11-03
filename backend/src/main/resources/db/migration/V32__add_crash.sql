-- 열세 번째 게임 크래시 추가(2026-11-03 사용자 결정: 모두가 보는 공유 판, 너구리가 걷다가 뛰다가 로켓을 타고 날아감, 최대 100배).
-- 바카라 공유 테이블(V26)처럼 테이블 하나가 game_sessions 한 줄이고, 처음 건 사람마다 session_players 한 줄(나가지 않음)이 생긴다.
-- 한 판은 game_rounds 한 줄, 한 사람 한 판에 bets 한 줄(대상 CRASH, 100칩 이상 100칩 단위)이다.
-- 서버가 판을 계속 진행한다: 베팅(10초) → 배수 상승(RUNNING) → 터짐 → 결과 보여 주기 → 다음 판(보는 사람이 없으면 쉼).
-- 하이로우(V23) 다음으로 게임 제약을 바꾸는 번호이며 제약은 V28까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO',
                                                                 'VIDEO_POKER', 'DRAGON_TIGER', 'RACCOON_HUNT', 'ULTIMATE_HOLDEM',
                                                                 'HOLDEM', 'HILO', 'CRASH'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE', 'VIDEO_POKER', 'DT_DRAGON', 'DT_TIGER', 'DT_TIE', 'DT_SUITED_TIE',
                   'RH_CAVE_1', 'RH_CAVE_2', 'RH_CAVE_3', 'UTH_ANTE', 'UTH_BLIND', 'UTH_PLAY', 'UTH_TRIPS', 'HOLDEM',
                   'HILO', 'CRASH')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$');

-- 크래시 테이블은 하나뿐이다.
CREATE TABLE crash_table (
    id            SMALLINT    PRIMARY KEY DEFAULT 1,
    session_id    BIGINT      NOT NULL UNIQUE REFERENCES game_sessions (id),
    -- IDLE: 쉬는 중, BETTING: 베팅 받는 중, RUNNING: 배수가 오르는 중, SHOWING: 터진 결과를 보여 주는 중.
    phase         VARCHAR(10) NOT NULL,
    round_id      BIGINT      REFERENCES game_rounds (id),
    -- BETTING이면 베팅 마감, SHOWING이면 다음 판으로 넘어갈 시각. RUNNING의 끝(터지는 시각)은 crash_rounds에서 계산한다.
    phase_ends_at TIMESTAMPTZ,
    CONSTRAINT crash_table_single CHECK (id = 1),
    CONSTRAINT crash_table_phase CHECK (phase IN ('IDLE', 'BETTING', 'RUNNING', 'SHOWING')),
    CONSTRAINT crash_table_phase_ends_at CHECK ((phase IN ('BETTING', 'SHOWING')) = (phase_ends_at IS NOT NULL)),
    CONSTRAINT crash_table_round CHECK (phase = 'IDLE' OR round_id IS NOT NULL)
);

-- 판마다 터지는 배수(판을 열 때 서버가 정하고 터지기 전에는 내보내지 않음), 배수가 오르기 시작한 시각, 터진 시각.
-- 배수는 오르기 시작한 뒤 t초에 e^(0.1t)이며, crash_point가 100.00이면 100배에 닿아 남은 사람 모두 100배를 받는다.
CREATE TABLE crash_rounds (
    round_id    BIGINT       PRIMARY KEY REFERENCES game_rounds (id),
    crash_point NUMERIC(5,2) NOT NULL,
    started_at  TIMESTAMPTZ,
    crashed_at  TIMESTAMPTZ,
    CONSTRAINT crash_rounds_point CHECK (crash_point BETWEEN 1.00 AND 100.00),
    CONSTRAINT crash_rounds_order CHECK (crashed_at IS NULL OR started_at IS NOT NULL)
);
CREATE INDEX crash_rounds_crashed ON crash_rounds (round_id) WHERE crashed_at IS NOT NULL;

-- 베팅마다 자동 멈춤 배수(없으면 직접 멈춤)와 실제로 멈춘 배수. 터질 때까지 멈추지 않았으면 cashout은 NULL(짐)이다.
CREATE TABLE crash_bets (
    bet_id       BIGINT       PRIMARY KEY REFERENCES bets (id),
    auto_cashout NUMERIC(5,2),
    cashout      NUMERIC(5,2),
    CONSTRAINT crash_bets_auto CHECK (auto_cashout IS NULL OR auto_cashout BETWEEN 1.01 AND 100.00),
    CONSTRAINT crash_bets_cashout CHECK (cashout IS NULL OR cashout BETWEEN 1.00 AND 100.00)
);

WITH crash AS (INSERT INTO game_sessions (game_type, status) VALUES ('CRASH', 'OPEN') RETURNING id)
INSERT INTO crash_table (session_id, phase) SELECT id, 'IDLE' FROM crash;
