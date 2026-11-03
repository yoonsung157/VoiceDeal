-- 열다섯·열여섯 번째 게임 바카라(스퀴즈)·드래곤타이거(스퀴즈) 추가(2026-11-04 사용자 결정: 공유 판이 아니라 혼자 하는 게임,
-- 내가 건 쪽의 마지막 카드 한 장을 직접 조여서 연다). 판·베팅·결과 저장은 혼자 하던 바카라·드래곤 타이거와 같다:
-- 사람마다 game_sessions 한 줄, 판마다 game_rounds, 자리마다 bets(바카라 PLAYER·BANKER·TIE, 드래곤타이거 DT_*),
-- 카드는 baccarat_results·dragon_tiger_results. 그래서 새 표 없이 게임 종류만 더한다. 제약은 V38까지의 값을 모두 유지한다.

ALTER TABLE game_sessions
    DROP CONSTRAINT game_sessions_game_type,
    ADD CONSTRAINT game_sessions_game_type CHECK (game_type IN ('BACCARAT', 'BLACKJACK', 'SEVEN_POKER', 'SLOT', 'ROULETTE', 'SIC_BO',
                                                                 'VIDEO_POKER', 'DRAGON_TIGER', 'RACCOON_HUNT', 'ULTIMATE_HOLDEM',
                                                                 'HOLDEM', 'HILO', 'CRASH', 'RACCOON_RACE',
                                                                 'BACCARAT_SQUEEZE', 'DRAGON_TIGER_SQUEEZE'));
