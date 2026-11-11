-- 포커 방(세븐 포커·텍사스 홀덤·하이로우)에 마지막 활동 시각을 둔다(2026-11-11 점검 ③).
-- 첫 판을 시작하지 않았거나 혼자 남아 다음 판 예약이 없는 방은 서버가 처리할 일이 없어 영원히 남았고,
-- 앉은 사람은 다른 게임·상점·칩 받기가 막혔다. 진행 중인 판도 예약된 판도 없이 오래 활동이 없으면 자리를 비우고 닫는다.
-- 기존 방은 지금 시각으로 시작해, 배포 직후 바로 닫히지 않고 정해진 시간 뒤에 정리된다.
ALTER TABLE seven_poker_rooms ADD COLUMN last_activity_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE holdem_rooms ADD COLUMN last_activity_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE hilo_rooms ADD COLUMN last_activity_at TIMESTAMPTZ NOT NULL DEFAULT now();
