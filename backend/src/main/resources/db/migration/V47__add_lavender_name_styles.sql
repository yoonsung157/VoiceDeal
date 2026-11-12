-- 연보라·청보라 계열 닉네임 테두리와 색깔(2026-11-12 사용자 지시 "테두리랑 닉네임 색에 약간 연보라느낌?? 파랑도 조금 섞이고 그런 색깔도 몇개 넣어봐").
-- 테두리 3개(라벤더·페리윙클·트와일라잇)와 색깔 3개(라벤더·페리윙클·트와일라잇)를 더한다. 트와일라잇은 연보라에서 하늘색으로 흐르는 그라데이션이다.
-- 무지개는 계속 맨 뒤에 보이도록 순서를 미룬다. 가격은 R__shop_prices.sql이 최종으로 정한다.
INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES
    ('FRAME_LAVENDER',   'NAME_FRAME', '라벤더',     40000,  6),
    ('FRAME_PERIWINKLE', 'NAME_FRAME', '페리윙클',   65000,  7),
    ('FRAME_TWILIGHT',   'NAME_FRAME', '트와일라잇', 100000, 8),
    ('COLOR_LAVENDER',   'NAME_COLOR', '라벤더',     30000,  7),
    ('COLOR_PERIWINKLE', 'NAME_COLOR', '페리윙클',   30000,  8),
    ('COLOR_TWILIGHT',   'NAME_COLOR', '트와일라잇', 65000,  9);

UPDATE shop_items SET sort_order = 9  WHERE id = 'FRAME_RAINBOW';
UPDATE shop_items SET sort_order = 10 WHERE id = 'COLOR_RAINBOW';
