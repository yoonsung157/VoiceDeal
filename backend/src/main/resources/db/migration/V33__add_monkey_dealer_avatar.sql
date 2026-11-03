-- 상점 캐릭터에 딜러 원숭이를 더한다(2026-11-03 사용자 지시 "가운데애로 딜러캐릭터 추가하자 가격은 8만원", 사용자가 준 새 원숭이 그림의 가운데).
-- 모자 원숭이(5) 다음에 놓고 왕 원숭이는 한 칸 뒤로 민다. 가격은 R__shop_prices.sql이 최종으로 정한다(80,000).
UPDATE shop_items SET sort_order = 7 WHERE id = 'AVATAR_MONKEY_KING';
INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES
    ('AVATAR_MONKEY_DEALER', 'AVATAR', '딜러 원숭이', 80000, 6);
