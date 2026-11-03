-- 닉네임 테두리(2026-11-03 사용자 지시 "상점에 닉네임 테두리 추가하자"). 상점의 네 번째 종류(NAME_FRAME)로 사고 하나를 착용한다.
-- 착용한 테두리는 상단 닉네임·멀티 자리·채팅·크래시 참가자·로비 랭킹에서 남들에게도 보인다. 기본은 테두리 없음(무료).
-- 가격은 R__shop_prices.sql이 최종으로 정한다.
ALTER TABLE shop_items DROP CONSTRAINT shop_items_kind_check;
ALTER TABLE shop_items ADD CONSTRAINT shop_items_kind_check CHECK (kind IN ('CARD_BACK', 'DEALER', 'AVATAR', 'NAME_FRAME'));

INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES
    ('FRAME_NONE',    'NAME_FRAME', '테두리 없음', 0,      1),
    ('FRAME_SILVER',  'NAME_FRAME', '은빛',       30000,  2),
    ('FRAME_GOLD',    'NAME_FRAME', '금빛',       50000,  3),
    ('FRAME_NEON',    'NAME_FRAME', '네온',       80000,  4),
    ('FRAME_RAINBOW', 'NAME_FRAME', '무지개',     150000, 5);

ALTER TABLE users ADD COLUMN name_frame VARCHAR(30) NOT NULL DEFAULT 'FRAME_NONE' REFERENCES shop_items (id);
