-- 블랙잭 추가(2026-10-31 승인). 걸린 금액마다 bets 행 하나를 둔다:
-- 본 손 HAND_1, 스플릿 손 HAND_2, 더블 추가금 DOUBLE_1/DOUBLE_2, 보험 INSURANCE.
-- 그래서 베팅당 차감 1회·정산 1회 제약은 그대로 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK'));

ALTER TABLE bets
    DROP CONSTRAINT bets_round_player,
    DROP CONSTRAINT bets_target,
    DROP CONSTRAINT bets_stake_amount,
    ADD CONSTRAINT bets_target CHECK (
        target IN ('PLAYER', 'BANKER', 'TIE', 'HAND_1', 'HAND_2', 'DOUBLE_1', 'DOUBLE_2', 'INSURANCE')),
    ADD CONSTRAINT bets_round_player_target UNIQUE (round_id, session_player_id, target),
    -- 보험만 원 베팅의 절반이라 50 단위다.
    ADD CONSTRAINT bets_stake_amount CHECK (
        CASE WHEN target = 'INSURANCE'
            THEN stake_amount BETWEEN 50 AND 5000 AND stake_amount % 50 = 0
            ELSE stake_amount BETWEEN 100 AND 10000 AND stake_amount % 100 = 0
        END);
-- 바카라는 한 판에 플레이어·뱅커·타이 중 하나에만 건다.
CREATE UNIQUE INDEX bets_baccarat_single_per_round ON bets (round_id, session_player_id)
    WHERE target IN ('PLAYER', 'BANKER', 'TIE');

-- 블랙잭 스탠드 한 번이 여러 베팅을 정산하므로 요청당 유형 하나 제약을 베팅별로 넓힌다.
-- bet_id가 없는 초기 지급·충전은 NULLS NOT DISTINCT로 요청당 한 번을 유지한다.
ALTER TABLE chip_transactions
    DROP CONSTRAINT chip_transactions_request_type,
    ADD CONSTRAINT chip_transactions_request_type_bet UNIQUE NULLS NOT DISTINCT (action_request_id, type, bet_id);

-- 진행 중인 판의 서버 전용 상태(남은 슈 순서·숨은 홀카드 포함). 응답에는 공개 가능한 부분만 내보낸다.
CREATE TABLE blackjack_rounds (
    round_id BIGINT      PRIMARY KEY REFERENCES game_rounds (id),
    phase    VARCHAR(20) NOT NULL,
    state    JSONB       NOT NULL,
    CONSTRAINT blackjack_rounds_phase CHECK (phase IN ('INSURANCE', 'PLAYER_TURN', 'SETTLED')),
    CONSTRAINT blackjack_rounds_state_object CHECK (jsonb_typeof(state) = 'object')
);
