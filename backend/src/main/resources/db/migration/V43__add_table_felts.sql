-- 테이블 바닥(2026-11-11 사용자 지시 "일단 1번 진행" — 상점에 더할 상품 제안 1번). 상점의 다섯 번째 종류(TABLE_FELT)로 사고 하나를 착용한다.
-- 착용한 바닥은 바카라·블랙잭·드래곤 타이거(스퀴즈 포함)·얼티밋 홀덤·텍사스 홀덤·세븐 포커·하이로우 테이블 바닥에 내 화면에서만 보인다.
-- 기본은 지금 바닥(네온)이고 무료다. 가격은 R__shop_prices.sql이 최종으로 정한다.
ALTER TABLE shop_items DROP CONSTRAINT shop_items_kind_check;
ALTER TABLE shop_items ADD CONSTRAINT shop_items_kind_check CHECK (kind IN ('CARD_BACK', 'DEALER', 'AVATAR', 'NAME_FRAME', 'TABLE_FELT'));

INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES
    ('FELT_NEON',     'TABLE_FELT', '기본 네온',     0,     1),
    ('FELT_GREEN',    'TABLE_FELT', '카지노 그린',   20000, 2),
    ('FELT_PURPLE',   'TABLE_FELT', '네온 퍼플',     20000, 3),
    ('FELT_VELVET',   'TABLE_FELT', '레드 벨벳',     30000, 4),
    ('FELT_MIDNIGHT', 'TABLE_FELT', '미드나잇 블루', 30000, 5),
    ('FELT_MARBLE',   'TABLE_FELT', '블랙 마블',     50000, 6);

ALTER TABLE users ADD COLUMN table_felt VARCHAR(30) NOT NULL DEFAULT 'FELT_NEON' REFERENCES shop_items (id);
