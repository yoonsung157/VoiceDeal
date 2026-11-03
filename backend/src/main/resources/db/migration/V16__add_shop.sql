-- 상점(2026-11-03 사용자 지시). 카드 뒷면 무늬와 딜러 캐릭터를 칩으로 사서 영구 소장하고, 종류마다 하나를 착용한다.
-- 가격 0인 기본 상품은 모두가 가진 것으로 보고 user_items에 넣지 않는다. 산 기록은 SHOP_PURCHASE(음수) 칩 거래로 남긴다.
CREATE TABLE shop_items (
    id         VARCHAR(30) PRIMARY KEY CHECK (id ~ '^[A-Z0-9_]{3,30}$'),
    kind       VARCHAR(10) NOT NULL CHECK (kind IN ('CARD_BACK', 'DEALER')),
    name       VARCHAR(30) NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 30),
    price      BIGINT      NOT NULL CHECK (price BETWEEN 0 AND 1000000),
    sort_order INT         NOT NULL
);
INSERT INTO shop_items(id, kind, name, price, sort_order) VALUES
    ('BACK_RACCOON',    'CARD_BACK', '너구리',        0,     1),
    ('BACK_NEON',       'CARD_BACK', '네온 그리드',   3000,  2),
    ('BACK_ROYAL',      'CARD_BACK', '로열 레드',     3000,  3),
    ('BACK_STAR',       'CARD_BACK', '미드나잇 스타', 5000,  4),
    ('BACK_GOLD',       'CARD_BACK', '골드 클래식',   10000, 5),
    ('DEALER_LAVENDER', 'DEALER',    '연보라 너구리', 0,     1),
    ('DEALER_MINT',     'DEALER',    '민트 너구리',   5000,  2),
    ('DEALER_PINK',     'DEALER',    '핑크 너구리',   5000,  3),
    ('DEALER_GOLD',     'DEALER',    '골드 너구리',   10000, 4);

CREATE TABLE user_items (
    user_id           BIGINT      NOT NULL REFERENCES users (id),
    item_id           VARCHAR(30) NOT NULL REFERENCES shop_items (id),
    action_request_id BIGINT      NOT NULL UNIQUE REFERENCES action_requests (id),
    transaction_id    BIGINT      NOT NULL UNIQUE REFERENCES chip_transactions (id),
    purchased_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, item_id)
);

-- 착용한 상품. 종류가 맞는지와 가졌는지는 서비스에서 검사한다.
ALTER TABLE users
    ADD COLUMN card_back VARCHAR(30) NOT NULL DEFAULT 'BACK_RACCOON' REFERENCES shop_items (id),
    ADD COLUMN dealer    VARCHAR(30) NOT NULL DEFAULT 'DEALER_LAVENDER' REFERENCES shop_items (id);

ALTER TABLE chip_transactions
    DROP CONSTRAINT chip_transactions_type,
    DROP CONSTRAINT chip_transactions_amount_sign,
    DROP CONSTRAINT chip_transactions_bet_required,
    ADD CONSTRAINT chip_transactions_type CHECK (type IN
        ('INITIAL_GRANT', 'TOP_UP', 'BET_DEBIT', 'SETTLEMENT', 'REFUND', 'POT_DEBIT', 'POT_RETURN', 'ADMIN_ADJUSTMENT', 'MESSAGE_GIFT', 'SHOP_PURCHASE')),
    ADD CONSTRAINT chip_transactions_amount_sign CHECK (
        CASE WHEN type = 'ADMIN_ADJUSTMENT' THEN amount <> 0
             WHEN type IN ('BET_DEBIT', 'POT_DEBIT', 'SHOP_PURCHASE') THEN amount < 0 ELSE amount > 0 END),
    ADD CONSTRAINT chip_transactions_bet_required CHECK (
        (type IN ('INITIAL_GRANT', 'TOP_UP', 'ADMIN_ADJUSTMENT', 'MESSAGE_GIFT', 'SHOP_PURCHASE')) = (bet_id IS NULL));
