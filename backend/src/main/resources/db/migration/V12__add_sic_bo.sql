-- 다이사이 추가(2026-11-02 승인).
-- 한 판이 game_rounds 하나이고, 건 자리마다 bets 한 줄(대상 SIC_BO_<자리>)을 둔다. 한 요청에서 차감·결과·정산을 끝낸다.
-- 자리별 금액은 기존 기본 조건(100~10,000, 100 단위)을 따르고, 한 판 합계 10,000칩 제한은 서버에서 검사한다.
-- 룰렛(V11) 다음 번호다. 제약은 V11까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$');

CREATE TABLE sic_bo_results (
    round_id BIGINT   PRIMARY KEY REFERENCES game_rounds (id),
    die_1    SMALLINT NOT NULL,
    die_2    SMALLINT NOT NULL,
    die_3    SMALLINT NOT NULL,
    CONSTRAINT sic_bo_results_dice CHECK (die_1 BETWEEN 1 AND 6 AND die_2 BETWEEN 1 AND 6 AND die_3 BETWEEN 1 AND 6)
);
