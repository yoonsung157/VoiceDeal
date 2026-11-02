-- 슬롯 추가(2026-11-02 승인).
-- 바카라처럼 한 스핀이 game_rounds 하나와 bets 하나(대상 SLOT)이고, 한 요청에서 차감·결과·정산을 끝낸다.
-- 스핀 금액은 기존 기본 조건(100~10,000, 100 단위)을 그대로 따른다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT'));

-- stops는 릴별 멈춘 칸 번호, reels는 릴별 위→아래 그림, line_wins는 당첨 줄(줄·그림·배수·지급액) 목록이다.
CREATE TABLE slot_results (
    round_id         BIGINT  PRIMARY KEY REFERENCES game_rounds (id),
    stops            JSONB   NOT NULL,
    reels            JSONB   NOT NULL,
    line_wins        JSONB   NOT NULL,
    total_multiplier INTEGER NOT NULL,
    CONSTRAINT slot_results_stops CHECK (jsonb_typeof(stops) = 'array' AND jsonb_array_length(stops) = 3),
    CONSTRAINT slot_results_reels CHECK (jsonb_typeof(reels) = 'array' AND jsonb_array_length(reels) = 3),
    CONSTRAINT slot_results_line_wins CHECK (jsonb_typeof(line_wins) = 'array' AND jsonb_array_length(line_wins) <= 5),
    CONSTRAINT slot_results_total_multiplier CHECK (total_multiplier >= 0)
);
