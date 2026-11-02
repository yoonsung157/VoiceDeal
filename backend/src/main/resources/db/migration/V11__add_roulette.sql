-- 룰렛 추가(2026-11-02 승인).
-- 슬롯처럼 한 판이 game_rounds 하나와 bets 하나(대상 ROULETTE, 금액은 여러 자리의 합계)이고, 한 요청에서 차감·결과·정산을 끝낸다.
-- 합계 금액은 기존 기본 조건(100~10,000, 100 단위)을 그대로 따른다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (
        game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE'));

-- bets는 자리별 금액·배당·당첨·지급 목록이다(숫자 37자리 + 바깥 12자리, 최대 49개).
CREATE TABLE roulette_results (
    round_id       BIGINT  PRIMARY KEY REFERENCES game_rounds (id),
    winning_number INTEGER NOT NULL,
    bets           JSONB   NOT NULL,
    total_payout   BIGINT  NOT NULL,
    CONSTRAINT roulette_results_winning_number CHECK (winning_number BETWEEN 0 AND 36),
    CONSTRAINT roulette_results_bets CHECK (
        jsonb_typeof(bets) = 'array' AND jsonb_array_length(bets) BETWEEN 1 AND 49),
    CONSTRAINT roulette_results_total_payout CHECK (total_payout >= 0)
);
