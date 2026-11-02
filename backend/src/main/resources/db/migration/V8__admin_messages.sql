-- 관리자가 회원에게 보내는 메시지. 칩을 붙이면 회원이 메시지함에서 "받기"를 눌러야 잔액에 들어간다.
-- 전체 발송은 보낼 때의 활성 회원마다 받은 메시지 한 줄을 만든다(나중에 가입한 회원은 받지 않는다).
CREATE TABLE admin_messages (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admin_user_id     BIGINT        NOT NULL REFERENCES users (id),
    action_request_id BIGINT        NOT NULL UNIQUE REFERENCES action_requests (id),
    audience          VARCHAR(10)   NOT NULL CHECK (audience IN ('USER', 'ALL')),
    title             VARCHAR(60)   NOT NULL CHECK (length(btrim(title)) BETWEEN 1 AND 60),
    body              VARCHAR(1000) NOT NULL CHECK (length(btrim(body)) BETWEEN 1 AND 1000),
    chip_amount       BIGINT        NOT NULL DEFAULT 0 CHECK (chip_amount BETWEEN 0 AND 10000000),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX admin_messages_created ON admin_messages (id DESC);

CREATE TABLE user_messages (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    message_id          BIGINT      NOT NULL REFERENCES admin_messages (id),
    user_id             BIGINT      NOT NULL REFERENCES users (id),
    read_at             TIMESTAMPTZ,
    claimed_at          TIMESTAMPTZ,
    claim_transaction_id BIGINT     UNIQUE REFERENCES chip_transactions (id),
    CONSTRAINT user_messages_once UNIQUE (message_id, user_id),
    CONSTRAINT user_messages_claim_pair CHECK ((claimed_at IS NULL) = (claim_transaction_id IS NULL)),
    CONSTRAINT user_messages_claim_read CHECK (claimed_at IS NULL OR read_at IS NOT NULL)
);
CREATE INDEX user_messages_inbox ON user_messages (user_id, id DESC);

-- 메시지 칩 받기는 MESSAGE_GIFT(양수, 베팅 없음)로 원장에 남긴다.
ALTER TABLE chip_transactions
    DROP CONSTRAINT chip_transactions_type,
    DROP CONSTRAINT chip_transactions_amount_sign,
    DROP CONSTRAINT chip_transactions_bet_required,
    ADD CONSTRAINT chip_transactions_type CHECK (type IN
        ('INITIAL_GRANT', 'TOP_UP', 'BET_DEBIT', 'SETTLEMENT', 'REFUND', 'POT_DEBIT', 'POT_RETURN', 'ADMIN_ADJUSTMENT', 'MESSAGE_GIFT')),
    ADD CONSTRAINT chip_transactions_amount_sign CHECK (
        CASE WHEN type = 'ADMIN_ADJUSTMENT' THEN amount <> 0
             WHEN type IN ('BET_DEBIT', 'POT_DEBIT') THEN amount < 0 ELSE amount > 0 END),
    ADD CONSTRAINT chip_transactions_bet_required CHECK (
        (type IN ('INITIAL_GRANT', 'TOP_UP', 'ADMIN_ADJUSTMENT', 'MESSAGE_GIFT')) = (bet_id IS NULL));
