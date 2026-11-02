-- 권한은 가입 입력이 아니라 운영자가 별도 부여한다. 기존 회원은 모두 일반 회원이다.
ALTER TABLE users ADD COLUMN role VARCHAR(10) NOT NULL DEFAULT 'USER'
    CONSTRAINT users_role CHECK (role IN ('USER', 'ADMIN'));

ALTER TABLE chip_transactions
    DROP CONSTRAINT chip_transactions_type,
    DROP CONSTRAINT chip_transactions_amount_sign,
    DROP CONSTRAINT chip_transactions_bet_required,
    ADD CONSTRAINT chip_transactions_type CHECK (type IN
        ('INITIAL_GRANT', 'TOP_UP', 'BET_DEBIT', 'SETTLEMENT', 'REFUND', 'POT_DEBIT', 'POT_RETURN', 'ADMIN_ADJUSTMENT')),
    ADD CONSTRAINT chip_transactions_amount_sign CHECK (
        CASE WHEN type = 'ADMIN_ADJUSTMENT' THEN amount <> 0
             WHEN type IN ('BET_DEBIT', 'POT_DEBIT') THEN amount < 0 ELSE amount > 0 END),
    ADD CONSTRAINT chip_transactions_bet_required CHECK (
        (type IN ('INITIAL_GRANT', 'TOP_UP', 'ADMIN_ADJUSTMENT')) = (bet_id IS NULL));

-- 관리자 요청의 주체와 거래 대상 회원은 다르므로 감사 기록으로 명시적으로 연결한다.
CREATE TABLE admin_balance_audits (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admin_user_id BIGINT NOT NULL REFERENCES users(id),
    target_user_id BIGINT NOT NULL REFERENCES users(id),
    action_request_id BIGINT NOT NULL UNIQUE REFERENCES action_requests(id),
    chip_transaction_id BIGINT NOT NULL UNIQUE REFERENCES chip_transactions(id),
    balance_before BIGINT NOT NULL CHECK (balance_before >= 0),
    balance_after BIGINT NOT NULL CHECK (balance_after >= 0),
    reason VARCHAR(300) NOT NULL CHECK (length(btrim(reason)) BETWEEN 5 AND 300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (balance_before <> balance_after)
);
CREATE INDEX admin_balance_audits_target ON admin_balance_audits(target_user_id, id DESC);
CREATE INDEX users_created_id ON users(created_at, id);
CREATE INDEX chip_transactions_created_id ON chip_transactions(created_at, id);
CREATE INDEX game_rounds_started_id ON game_rounds(started_at, id);
