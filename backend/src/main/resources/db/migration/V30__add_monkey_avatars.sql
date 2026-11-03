-- 상점 캐릭터에 원숭이 3종을 더한다(2026-11-03 사용자 지시, 사용자가 준 원숭이 그림 한 장을 셋으로 나눔).
-- 너구리 캐릭터(V24) 뒤에 놓는다. 가격은 R__shop_prices.sql이 최종으로 정한다(누더기 원숭이 50,000·모자 원숭이 80,000·왕 원숭이 200,000).
INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES
    ('AVATAR_MONKEY_BEGGAR', 'AVATAR', '누더기 원숭이', 50000,  4),
    ('AVATAR_MONKEY_HOODIE', 'AVATAR', '모자 원숭이',   80000,  5),
    ('AVATAR_MONKEY_KING',   'AVATAR', '왕 원숭이',     200000, 6);
