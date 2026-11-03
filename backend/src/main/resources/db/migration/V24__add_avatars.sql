-- 멀티플레이 자리에 보이는 자기 캐릭터(2026-11-03 사용자 지시). 상점의 세 번째 종류(AVATAR)로 사고 하나를 착용한다.
-- 그림은 사용자가 준 너구리 3장: 누더기 너구리는 기본(무료), 후드 너구리 80,000, 왕 너구리 200,000. 가격은 R__shop_prices.sql이 최종으로 정한다.
ALTER TABLE shop_items DROP CONSTRAINT shop_items_kind_check;
ALTER TABLE shop_items ADD CONSTRAINT shop_items_kind_check CHECK (kind IN ('CARD_BACK', 'DEALER', 'AVATAR'));

INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES
    ('AVATAR_BEGGAR', 'AVATAR', '누더기 너구리', 0,      1),
    ('AVATAR_HOODIE', 'AVATAR', '후드 너구리',   80000,  2),
    ('AVATAR_KING',   'AVATAR', '왕 너구리',     200000, 3);

ALTER TABLE users ADD COLUMN avatar VARCHAR(30) NOT NULL DEFAULT 'AVATAR_BEGGAR' REFERENCES shop_items (id);
