-- 비디오 포커 추가(2026-11-03 승인, Jacks or Better 8/5).
-- 한 판이 game_rounds 하나와 bets 하나(대상 VIDEO_POKER)이고, 카드 받기 → 남기고 바꾸기 두 요청으로 진행한다.
-- 판돈은 기존 기본 조건(100~10,000, 100 단위)을 그대로 따른다. 제약은 V12까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (
        game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO', 'VIDEO_POKER'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE', 'VIDEO_POKER')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$');

-- 판의 서버 전용 상태(받은 5장·남긴 카드·남은 덱 순서). 응답에는 남은 덱을 내보내지 않는다.
-- 끝난 판은 최종 5장·족보·지급을 남기고 덱은 비운다.
CREATE TABLE video_poker_rounds (
    round_id       BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    phase          VARCHAR(20) NOT NULL,
    state          JSONB       NOT NULL,
    last_action_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT video_poker_rounds_phase CHECK (phase IN ('DEALT', 'SETTLED')),
    CONSTRAINT video_poker_rounds_state_object CHECK (jsonb_typeof(state) = 'object')
);
