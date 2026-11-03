-- 바카라 최대 베팅을 없앤다(2026-11-03 사용자 결정 "바카라 배팅제한 풀자" → 잔액까지 무제한).
-- 플레이어·뱅커·타이는 100칩 이상 100칩 단위면 얼마든 걸 수 있다(잔액 검사는 서버가 한다). 다른 대상의 제약은 V23 그대로다.

ALTER TABLE bets
    DROP CONSTRAINT bets_stake_amount,
    ADD CONSTRAINT bets_stake_amount CHECK (
        CASE
            WHEN target = 'INSURANCE' THEN stake_amount BETWEEN 50 AND 5000 AND stake_amount % 50 = 0
            WHEN target IN ('SEVEN_POKER', 'HILO') THEN stake_amount >= 100
            WHEN target = 'HOLDEM' THEN stake_amount >= 0
            WHEN target IN ('PLAYER', 'BANKER', 'TIE') THEN stake_amount >= 100 AND stake_amount % 100 = 0
            ELSE stake_amount BETWEEN 100 AND 10000 AND stake_amount % 100 = 0
        END);
