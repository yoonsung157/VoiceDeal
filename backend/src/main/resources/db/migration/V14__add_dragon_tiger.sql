-- 드래곤 타이거 추가(2026-11-03 사용자 결정).
-- 한 판이 game_rounds 하나이고, 건 자리마다 bets 한 줄(대상 DT_<자리>)을 둔다. 한 요청에서 차감·결과·정산을 끝낸다.
-- 자리별 금액은 기존 기본 조건(100~10,000, 100 단위)을 따르고, 한 판 합계 10,000칩 제한은 서버에서 검사한다.
-- 타이에서 드래곤·타이거 베팅의 절반 반환은 outcome LOSE + payout_amount(원금의 절반)로 남긴다.
-- 비디오 포커(V13) 다음 번호다. 제약은 V13까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO',
                                                                 'VIDEO_POKER', 'DRAGON_TIGER'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE', 'VIDEO_POKER', 'DT_DRAGON', 'DT_TIGER', 'DT_TIE', 'DT_SUITED_TIE')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$');

CREATE TABLE dragon_tiger_results (
    round_id    BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    dragon_suit VARCHAR(10) NOT NULL,
    dragon_rank SMALLINT    NOT NULL,
    tiger_suit  VARCHAR(10) NOT NULL,
    tiger_rank  SMALLINT    NOT NULL,
    winner      VARCHAR(10) NOT NULL,
    CONSTRAINT dragon_tiger_results_suits CHECK (dragon_suit IN ('SPADES', 'HEARTS', 'DIAMONDS', 'CLUBS')
                                                 AND tiger_suit IN ('SPADES', 'HEARTS', 'DIAMONDS', 'CLUBS')),
    CONSTRAINT dragon_tiger_results_ranks CHECK (dragon_rank BETWEEN 1 AND 13 AND tiger_rank BETWEEN 1 AND 13),
    CONSTRAINT dragon_tiger_results_winner CHECK (
        (winner = 'DRAGON' AND dragon_rank > tiger_rank)
        OR (winner = 'TIGER' AND dragon_rank < tiger_rank)
        OR (winner = 'TIE' AND dragon_rank = tiger_rank))
);
