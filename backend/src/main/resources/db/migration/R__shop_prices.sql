-- 상점 가격표. 버전 마이그레이션(V*) 뒤에 돌고, 이 파일을 고치면 다음 배포 때 다시 돈다. 가격을 바꿀 때는 여기만 고친다.
-- 버전 번호를 쓰지 않아 다른 세션이 예약한 V 번호와 순서가 엉키지 않는다.
-- 기본 상품(너구리 뒷면·기본 너구리)은 무료로 둔다. 이미 산 회원의 소장은 그대로다.
-- 2026-11-03 사용자 결정: 카드 뒷면 20,000(골드 클래식 30,000), 너구리 색 20,000, 펭귄 50,000.
-- 같은 날 캐릭터(V24): 누더기 너구리 기본, 후드 너구리 80,000, 왕 너구리 200,000.
-- 같은 날 원숭이 캐릭터(V30): "너구리랑 같은데 누더기 원숭이 5만" → 누더기 원숭이 50,000, 모자 원숭이 80,000, 왕 원숭이 200,000.
-- 같은 날 딜러 원숭이(V33): "가격은 8만원" → 80,000. V35에서 딜러 캐릭터 '원숭이'(DEALER_MONKEY)로 옮겼다.
-- 같은 날 닉네임 테두리(V39): 은빛 30,000, 금빛 50,000, 네온 80,000, 무지개 150,000(사용자 결정 "은빛부터 순서대로 3만 5만 8만 15만").
-- 2026-11-11 테이블 바닥(V43): 기본 네온 무료, 카지노 그린·네온 퍼플 20,000, 레드 벨벳·미드나잇 블루 30,000, 블랙 마블 50,000(사용자가 가격을 정하지 않아 카드 뒷면 가격대에 맞춤).
-- 같은 날 닉네임 색깔(V44): 기본 무료, 시안·라임 20,000, 핑크 30,000, 골드 50,000, 무지개 100,000(사용자가 가격을 정하지 않아 테두리보다 조금 낮게 맞춤).
-- 2026-11-11 사용자 지시 "상품들 가격들도 최소 30000원으로 올리고 조금씩 상향조정하자": 유료 상품을 모두 약 25% 올려 5,000 단위로 맞추고 최소 30,000으로 했다(기본 무료 상품은 그대로).
--   카드 뒷면 30,000(골드 40,000), 딜러 색 30,000·펭귄 65,000·원숭이 100,000, 캐릭터 후드 100,000·왕 250,000·누더기 원숭이 65,000·모자 원숭이 100,000·왕 원숭이 250,000,
--   테두리 은빛 40,000·금빛 65,000·네온 100,000·무지개 190,000, 바닥 그린·퍼플 30,000·벨벳·미드나잇 40,000·마블 65,000, 색깔 시안·라임 30,000·핑크 40,000·골드 65,000·무지개 125,000.
-- 2026-11-12 연보라·청보라 계열(V47): 테두리 라벤더 40,000·페리윙클 65,000·트와일라잇 100,000, 색깔 라벤더·페리윙클 30,000·트와일라잇 65,000(사용자가 가격을 정하지 않아 같은 종류의 기존 가격대에 맞춤).
-- 위 날짜별 줄의 가격은 그때 정한 값이다.
-- 상점 표(V16) 전 버전까지만 올리는 시험(target)에서도 반복 마이그레이션은 돌므로, 표가 없으면 건너뛴다.
DO $$
BEGIN
    IF to_regclass('shop_items') IS NOT NULL THEN
        UPDATE shop_items SET price = CASE id
            WHEN 'BACK_RACCOON'   THEN 0
            WHEN 'BACK_NEON'      THEN 30000
            WHEN 'BACK_ROYAL'     THEN 30000
            WHEN 'BACK_STAR'      THEN 30000
            WHEN 'BACK_GOLD'      THEN 40000
            WHEN 'DEALER_CLASSIC' THEN 0
            WHEN 'DEALER_MINT'    THEN 30000
            WHEN 'DEALER_PINK'    THEN 30000
            WHEN 'DEALER_GOLD'    THEN 30000
            WHEN 'DEALER_PENGUIN' THEN 65000
            WHEN 'DEALER_MONKEY'  THEN 100000
            WHEN 'AVATAR_BEGGAR'  THEN 0
            WHEN 'AVATAR_HOODIE'  THEN 100000
            WHEN 'AVATAR_KING'    THEN 250000
            WHEN 'AVATAR_MONKEY_BEGGAR' THEN 65000
            WHEN 'AVATAR_MONKEY_HOODIE' THEN 100000
            WHEN 'AVATAR_MONKEY_KING'   THEN 250000
            WHEN 'FRAME_NONE'    THEN 0
            WHEN 'FRAME_SILVER'  THEN 40000
            WHEN 'FRAME_GOLD'    THEN 65000
            WHEN 'FRAME_NEON'    THEN 100000
            WHEN 'FRAME_RAINBOW' THEN 190000
            WHEN 'FRAME_LAVENDER'   THEN 40000
            WHEN 'FRAME_PERIWINKLE' THEN 65000
            WHEN 'FRAME_TWILIGHT'   THEN 100000
            WHEN 'FELT_NEON'     THEN 0
            WHEN 'FELT_GREEN'    THEN 30000
            WHEN 'FELT_PURPLE'   THEN 30000
            WHEN 'FELT_VELVET'   THEN 40000
            WHEN 'FELT_MIDNIGHT' THEN 40000
            WHEN 'FELT_MARBLE'   THEN 65000
            WHEN 'COLOR_NONE'    THEN 0
            WHEN 'COLOR_CYAN'    THEN 30000
            WHEN 'COLOR_LIME'    THEN 30000
            WHEN 'COLOR_PINK'    THEN 40000
            WHEN 'COLOR_GOLD'    THEN 65000
            WHEN 'COLOR_RAINBOW' THEN 125000
            WHEN 'COLOR_LAVENDER'   THEN 30000
            WHEN 'COLOR_PERIWINKLE' THEN 30000
            WHEN 'COLOR_TWILIGHT'   THEN 65000
            ELSE price END;
    END IF;
END $$;
