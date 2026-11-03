-- 딜러 원숭이를 "내 캐릭터"(AVATAR, V33)에서 "딜러 캐릭터"(DEALER)로 옮긴다(2026-11-03 사용자 지시 "아니 딜러캐릭터에 넣어야지 내 캐릭터말고").
-- 딜러 상품 이름처럼 '원숭이'로 하고 펭귄(5) 다음에 둔다. 가격은 R__shop_prices.sql이 정한다(80,000).
-- 운영에서 V33 배포 뒤 산 사람은 0명이었지만, 혹시 있으면 소장은 새 상품으로 옮기고 착용은 기본 캐릭터로 되돌린다.
INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES ('DEALER_MONKEY', 'DEALER', '원숭이', 80000, 6);
UPDATE user_items SET item_id = 'DEALER_MONKEY' WHERE item_id = 'AVATAR_MONKEY_DEALER';
UPDATE users SET avatar = 'AVATAR_BEGGAR' WHERE avatar = 'AVATAR_MONKEY_DEALER';
DELETE FROM shop_items WHERE id = 'AVATAR_MONKEY_DEALER';
UPDATE shop_items SET sort_order = 6 WHERE id = 'AVATAR_MONKEY_KING';
