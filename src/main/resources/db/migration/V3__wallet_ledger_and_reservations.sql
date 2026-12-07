-- SecureTrade V3: Add reserved balances and immutable wallet transaction ledger

ALTER TABLE wallets
    ADD COLUMN reserved_balance NUMERIC(20, 4) NOT NULL DEFAULT 0
        CHECK (reserved_balance >= 0);

CREATE TABLE wallet_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    wallet_id UUID NOT NULL REFERENCES wallets(id),
    transaction_type VARCHAR(30) NOT NULL
        CHECK (transaction_type IN (
            'DEPOSIT',
            'WITHDRAWAL',
            'RESERVE',
            'RELEASE',
            'SETTLEMENT_DEBIT',
            'SETTLEMENT_CREDIT'
        )),
    amount NUMERIC(20, 4) NOT NULL CHECK (amount > 0),
    available_delta NUMERIC(20, 4) NOT NULL,
    reserved_delta NUMERIC(20, 4) NOT NULL,
    available_balance_after NUMERIC(20, 4) NOT NULL CHECK (available_balance_after >= 0),
    reserved_balance_after NUMERIC(20, 4) NOT NULL CHECK (reserved_balance_after >= 0),
    reference_type VARCHAR(50),
    reference_id VARCHAR(100),
    idempotency_key VARCHAR(100),
    description VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_wallet_transactions_wallet_created
    ON wallet_transactions (wallet_id, created_at DESC, id DESC);

CREATE UNIQUE INDEX uq_wallet_transactions_idempotency
    ON wallet_transactions (wallet_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
