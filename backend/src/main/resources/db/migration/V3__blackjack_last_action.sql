-- 3시간 동안 행동이 없는 블랙잭 판을 자동으로 끝내기 위해 마지막 행동 시각을 둔다(2026-11-01 승인).
-- 기존 판은 이 마이그레이션 시각부터 센다.
ALTER TABLE blackjack_rounds
    ADD COLUMN last_action_at TIMESTAMPTZ NOT NULL DEFAULT now();
