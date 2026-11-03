-- 혼자 하는 게임 모두 최대 베팅을 없앤다(2026-11-03 사용자 지시 "블랙잭이나 드래곤타이거 같은 게임들도 싹다 배팅제한 없애고").
-- 바카라(V27)처럼 100칩 이상 100칩 단위면 얼마든 걸 수 있다(잔액 검사는 서버가 한다).
-- 블랙잭 보험은 원 베팅의 절반이라 50칩 이상 50칩 단위로만 남긴다. 포커 계열 대상의 제약은 그대로다.
ALTER TABLE bets
    DROP CONSTRAINT bets_stake_amount,
    ADD CONSTRAINT bets_stake_amount CHECK (
        CASE
            WHEN target = 'INSURANCE' THEN stake_amount >= 50 AND stake_amount % 50 = 0
            WHEN target IN ('SEVEN_POKER', 'HILO') THEN stake_amount >= 100
            WHEN target = 'HOLDEM' THEN stake_amount >= 0
            ELSE stake_amount >= 100 AND stake_amount % 100 = 0
        END);
