-- 닉네임 색깔(2026-11-11 사용자 지시 "닉네임 테두리에 닉네임 글자색깔도 변하는데 글자색깔은 다 하얀색으로 바꾸고 닉네임 색깔 변경도 탭을 하나 만들어서 하자").
-- 상점의 여섯 번째 종류(NAME_COLOR)로 사고 하나를 착용한다. 테두리처럼 상단 닉네임·멀티 자리·채팅·크래시 참가자·랭킹·친구에서 남들에게도 보인다.
-- 기본은 색 바꾸지 않음(무료). 가격은 R__shop_prices.sql이 최종으로 정한다.
ALTER TABLE shop_items DROP CONSTRAINT shop_items_kind_check;
ALTER TABLE shop_items ADD CONSTRAINT shop_items_kind_check CHECK (kind IN ('CARD_BACK', 'DEALER', 'AVATAR', 'NAME_FRAME', 'TABLE_FELT', 'NAME_COLOR'));

INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES
    ('COLOR_NONE',    'NAME_COLOR', '기본',   0,      1),
    ('COLOR_CYAN',    'NAME_COLOR', '시안',   20000,  2),
    ('COLOR_LIME',    'NAME_COLOR', '라임',   20000,  3),
    ('COLOR_PINK',    'NAME_COLOR', '핑크',   30000,  4),
    ('COLOR_GOLD',    'NAME_COLOR', '골드',   50000,  5),
    ('COLOR_RAINBOW', 'NAME_COLOR', '무지개', 100000, 6);

ALTER TABLE users ADD COLUMN name_color VARCHAR(30) NOT NULL DEFAULT 'COLOR_NONE' REFERENCES shop_items (id);
