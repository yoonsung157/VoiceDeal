-- 바카라·드래곤 타이거를 모두가 함께 보는 공유 테이블로 바꾼다(2026-11-03 사용자 결정).
-- 게임마다 테이블 하나가 game_sessions 한 줄이고, 처음 건 사람마다 session_players 한 줄(나가지 않음)이 생긴다.
-- 한 판은 game_rounds 한 줄이며, 결과는 지금처럼 baccarat_results·dragon_tiger_results에 둔다.
-- 서버가 판을 계속 진행한다: 베팅(15초) → 마감 → 슈에서 배분·정산 → 결과 보여 주기 → 다음 판(보는 사람이 없으면 쉼).

-- 혼자 하던 예전 세션은 닫는다(예전 판·베팅·거래 기록은 그대로 남는다). 한 판이 한 트랜잭션이라 진행 중인 판은 없다.
UPDATE session_players SET left_at = now()
WHERE left_at IS NULL
  AND session_id IN (SELECT id FROM game_sessions WHERE status = 'OPEN' AND game_type IN ('BACCARAT', 'DRAGON_TIGER'));
UPDATE game_sessions SET status = 'CLOSED', closed_at = now()
WHERE status = 'OPEN' AND game_type IN ('BACCARAT', 'DRAGON_TIGER');

-- 마감 전 취소한 베팅(REFUNDED)은 같은 판 같은 자리에 다시 걸 수 있게 한다.
ALTER TABLE bets DROP CONSTRAINT bets_round_player_target;
CREATE UNIQUE INDEX bets_round_player_target_active ON bets (round_id, session_player_id, target) WHERE status <> 'REFUNDED';
DROP INDEX bets_baccarat_single_per_round;
CREATE UNIQUE INDEX bets_baccarat_single_per_round ON bets (round_id, session_player_id)
    WHERE target IN ('PLAYER', 'BANKER', 'TIE') AND status <> 'REFUNDED';

CREATE TABLE live_tables (
    game_type     VARCHAR(20) PRIMARY KEY,
    session_id    BIGINT      NOT NULL UNIQUE REFERENCES game_sessions (id),
    -- IDLE: 쉬는 중, BETTING: 베팅 받는 중, CLOSING: 마감해 정산 대기, SHOWING: 결과를 보여 주는 중.
    phase         VARCHAR(10) NOT NULL,
    -- 지금(또는 마지막) 판. 처음 한 판도 열리기 전에는 NULL이다.
    round_id      BIGINT      REFERENCES game_rounds (id),
    -- BETTING이면 베팅 마감, SHOWING이면 다음 판으로 넘어갈 시각.
    phase_ends_at TIMESTAMPTZ,
    -- 슈 번호와 섞인 카드 전체, 다음에 뽑을 위치. 남은 카드가 1/5 아래면 판 사이에 새로 섞는다.
    shoe_no       INTEGER     NOT NULL DEFAULT 0,
    shoe          JSONB       NOT NULL DEFAULT '[]',
    shoe_pos      INTEGER     NOT NULL DEFAULT 0,
    CONSTRAINT live_tables_game_type CHECK (game_type IN ('BACCARAT', 'DRAGON_TIGER')),
    CONSTRAINT live_tables_phase CHECK (phase IN ('IDLE', 'BETTING', 'CLOSING', 'SHOWING')),
    CONSTRAINT live_tables_phase_ends_at CHECK ((phase IN ('BETTING', 'SHOWING')) = (phase_ends_at IS NOT NULL)),
    CONSTRAINT live_tables_round CHECK (phase = 'IDLE' OR round_id IS NOT NULL),
    CONSTRAINT live_tables_shoe_array CHECK (jsonb_typeof(shoe) = 'array'),
    CONSTRAINT live_tables_shoe_pos CHECK (shoe_pos >= 0)
);

-- 공유 테이블의 판마다 슈 번호(결과 기록판은 슈마다 새로 시작)와 베팅 마감 시각.
CREATE TABLE live_table_rounds (
    round_id        BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    game_type       VARCHAR(20) NOT NULL REFERENCES live_tables (game_type),
    shoe_no         INTEGER     NOT NULL,
    betting_ends_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT live_table_rounds_shoe_no_positive CHECK (shoe_no > 0)
);
CREATE INDEX live_table_rounds_shoe ON live_table_rounds (game_type, shoe_no, round_id);

WITH baccarat AS (INSERT INTO game_sessions (game_type, status) VALUES ('BACCARAT', 'OPEN') RETURNING id)
INSERT INTO live_tables (game_type, session_id, phase) SELECT 'BACCARAT', id, 'IDLE' FROM baccarat;
WITH dragon_tiger AS (INSERT INTO game_sessions (game_type, status) VALUES ('DRAGON_TIGER', 'OPEN') RETURNING id)
INSERT INTO live_tables (game_type, session_id, phase) SELECT 'DRAGON_TIGER', id, 'IDLE' FROM dragon_tiger;
