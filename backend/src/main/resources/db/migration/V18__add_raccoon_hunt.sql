-- 너구리 찾기 추가(2026-11-03 사용자 결정).
-- 동굴 3개 중 너구리가 나올 동굴 하나에 건다. 한 판이 game_rounds 하나, 베팅은 bets 한 줄(대상 RH_CAVE_<번호>)이다.
-- 맞히면 원금 포함 2.9배, 금액은 기존 기본 조건(100~10,000, 100 단위)을 따른다.
-- V17은 펭귄 딜러가 예약했다. 제약은 V14까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO',
                                                                 'VIDEO_POKER', 'DRAGON_TIGER', 'RACCOON_HUNT'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE', 'VIDEO_POKER', 'DT_DRAGON', 'DT_TIGER', 'DT_TIE', 'DT_SUITED_TIE',
                   'RH_CAVE_1', 'RH_CAVE_2', 'RH_CAVE_3')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$');

-- 너구리가 들어간 동굴(연출용)과 나온 동굴(승패). 둘 다 서버가 정한다.
CREATE TABLE raccoon_hunt_results (
    round_id   BIGINT   PRIMARY KEY REFERENCES game_rounds (id),
    entry_cave SMALLINT NOT NULL,
    exit_cave  SMALLINT NOT NULL,
    CONSTRAINT raccoon_hunt_results_caves CHECK (entry_cave BETWEEN 1 AND 3 AND exit_cave BETWEEN 1 AND 3)
);
