-- 얼티밋 텍사스 홀덤 추가(2026-11-03 사용자 결정: 표준 규칙 + 트립스).
-- 한 판이 game_rounds 하나이고, 자리마다 bets 한 줄(대상 UTH_ANTE·UTH_BLIND·UTH_PLAY·UTH_TRIPS)을 둔다.
-- 카드 받기 → 프리플롭·플롭·리버 행동 요청으로 진행하며, 딜러 카드·안 연 보드는 서버 전용 상태(JSON)에만 둔다.
-- 금액은 기존 기본 조건(100~10,000, 100 단위)을 따른다. 너구리 찾기(V18) 다음 번호이며 제약은 V18까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO',
                                                                 'VIDEO_POKER', 'DRAGON_TIGER', 'RACCOON_HUNT', 'ULTIMATE_HOLDEM'));

ALTER TABLE bets
    DROP CONSTRAINT bets_target,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE', 'SEVEN_POKER',
                   'SLOT', 'ROULETTE', 'VIDEO_POKER', 'DT_DRAGON', 'DT_TIGER', 'DT_TIE', 'DT_SUITED_TIE',
                   'RH_CAVE_1', 'RH_CAVE_2', 'RH_CAVE_3', 'UTH_ANTE', 'UTH_BLIND', 'UTH_PLAY', 'UTH_TRIPS')
        OR target ~ '^SIC_BO_(SMALL|BIG|ODD|EVEN|ANY_TRIPLE|TOTAL_([4-9]|1[0-7])|(SINGLE|DOUBLE|TRIPLE)_[1-6]|PAIR_(1[2-6]|2[3-6]|3[4-6]|4[56]|56))$');

-- 판의 서버 전용 상태(플레이어·딜러 2장씩, 보드 5장, 단계, 금액). 응답에는 정산 전 딜러 카드와 안 연 보드를 내보내지 않는다.
CREATE TABLE ultimate_holdem_rounds (
    round_id       BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    phase          VARCHAR(20) NOT NULL,
    state          JSONB       NOT NULL,
    last_action_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ultimate_holdem_rounds_phase CHECK (phase IN ('PREFLOP', 'FLOP', 'RIVER', 'SETTLED')),
    CONSTRAINT ultimate_holdem_rounds_state_object CHECK (jsonb_typeof(state) = 'object')
);
